import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { once } from "node:events";
import { mkdir, mkdtemp, readdir, readFile, rm, symlink, writeFile } from "node:fs/promises";
import { createServer } from "node:http";
import { syncBuiltinESMExports } from "node:module";
import { tmpdir } from "node:os";
import path from "node:path";
import test, { type TestContext } from "node:test";
// oxlint-disable-next-line no-restricted-imports -- mocks the module's setTimeout, so the test needs the module object
import timers from "node:timers/promises";
import {
	collectTraces,
	finishMeasurement,
	redactOutput,
	upload,
} from "../../../main/resources/agent/gateway-run.ts";

await test("gateway shutdown still collects the exit after two denied signals", async (context) => {
	const child = spawn(process.execPath, ["-e", "setTimeout(() => {}, 20000)"], { stdio: "ignore" });
	const kill = child.kill.bind(child);
	const refused: (NodeJS.Signals | number | undefined)[] = [];
	context.mock.method(child, "kill", (signal?: NodeJS.Signals | number) => {
		refused.push(signal);
		try {
			child.emit(
				"error",
				Object.assign(new Error("kill EPERM"), { code: "EPERM", syscall: "kill" }),
			);
		} finally {
			if (refused.length === 2) {
				kill("SIGTERM");
			}
		}
		return false;
	});
	try {
		assert.deepEqual(await finishMeasurement(child, Date.now()), { exitCode: 143, timedOut: true });
		assert.deepEqual(refused, ["SIGTERM", "SIGKILL"]);
	} finally {
		kill("SIGKILL");
	}
});

function traceManifest(text: string) {
	const value: unknown = JSON.parse(text);
	assert.ok(typeof value === "object" && value !== null);
	assert.ok("sessionScanTruncated" in value && typeof value.sessionScanTruncated === "boolean");
	assert.ok("sessions" in value && Array.isArray(value.sessions));
	const sessions: unknown[] = value.sessions;
	return { sessionScanTruncated: value.sessionScanTruncated, sessions };
}

function omission(session: unknown) {
	assert.ok(typeof session === "object" && session !== null);
	assert.ok("file" in session && "omitted" in session && "summary" in session);
	return { file: session.file, omitted: session.omitted, summary: session.summary };
}

const CREDENTIAL = "eyJhbGciOiJIUzI1NiJ9.attempt-credential.signature";
/** Words a session read or wrote about a person; none of them may reach the metadata a transcript keeps alone. */
const PERSONAL = [
	"Jane Roe",
	"/workspace/inputs/people/7/person.json",
	"jane-roe-practice",
	"jane_roe_tool",
];

/** One native session file as Pi 1.0 writes it: header, binding, opening, tool call and result, compaction. */
function nativeSession(versionBinding?: Record<string, unknown>): string {
	const at = "2026-10-09T12:00:00.000Z";
	return `${[
		{ type: "session", version: 3, id: "s1", timestamp: at, cwd: "/workspace" },
		{
			type: "custom",
			id: "e1",
			parentId: null,
			timestamp: at,
			customType: "hephaestus.review-session",
			data: {
				phase: "practice",
				practiceSlug: "jane-roe-practice",
				...(versionBinding ?? { practiceVersionId: "9007199254740993" }),
				model: "Jane Roe",
				jobId: "11111111-1111-4111-8111-111111111111",
				workspaceId: "7",
				openedAt: at,
			},
		},
		{
			type: "message",
			id: "e2",
			parentId: "e1",
			timestamp: at,
			message: {
				role: "user",
				content: [{ type: "text", text: "Review the work of Jane Roe" }],
				timestamp: 0,
			},
		},
		{
			type: "message",
			id: "e3",
			parentId: "e2",
			timestamp: at,
			message: {
				role: "assistant",
				content: [
					{ type: "text", text: "Jane Roe wrote this" },
					{
						type: "toolCall",
						id: "c1",
						name: "read",
						arguments: { path: "/workspace/inputs/people/7/person.json", token: CREDENTIAL },
					},
					{ type: "toolCall", id: "c2", name: "jane_roe_tool", arguments: {} },
					{ type: "toolCall", id: "c3", name: "upsert_problem", arguments: { key: "jane-roe" } },
					{ type: "toolCall", id: "c4", name: "remove_problem", arguments: { key: "jane-roe" } },
					{ type: "toolCall", id: "c5", name: "read_problem", arguments: { key: "jane-roe" } },
				],
				api: "openai-responses",
				provider: "hephaestus",
				model: "Jane Roe",
				usage: { input: 100, output: 20, cacheRead: 5, cacheWrite: 1, totalTokens: 126 },
				stopReason: "toolUse",
				timestamp: 0,
			},
		},
		{
			type: "message",
			id: "e4",
			parentId: "e3",
			timestamp: at,
			message: {
				role: "toolResult",
				toolCallId: "c1",
				toolName: "read",
				content: [{ type: "text", text: "Jane Roe <jane@example.com>" }],
				isError: true,
				timestamp: 0,
			},
		},
		{
			type: "compaction",
			id: "e5",
			parentId: "e4",
			timestamp: at,
			summary: "Jane Roe was reviewed",
			firstKeptEntryId: "e2",
			tokensBefore: 1000,
		},
	]
		.map((entry) => JSON.stringify(entry))
		.join("\n")}\n`;
}

async function collected(context: TestContext) {
	const directory = await mkdtemp(path.join(tmpdir(), "gateway-traces-"));
	context.after(async () => rm(directory, { recursive: true, force: true }));
	const sessions = path.join(directory, ".sessions");
	const out = path.join(directory, "out");
	await mkdir(sessions);
	await mkdir(path.join(out, "traces"), { recursive: true });
	await writeFile(path.join(out, "result.json"), "{}");
	return { sessions, out };
}

void test("the result's files and its sessions carry neither the attempt credential nor another signed token", async (context) => {
	const { sessions, out } = await collected(context);
	const found = "eyJhbGciOiJFUzI1NiJ9.eyJzYW5kYm94X2lkIjoiZm91bmQifQ.c2lnbmF0dXJlLXNlbnRpbmVs";
	await writeFile(
		path.join(out, "result.json"),
		JSON.stringify({ summary: `a tool printed ${CREDENTIAL} and ${found}` }),
	);
	await writeFile(
		path.join(sessions, "2026-10-09_s1.jsonl"),
		nativeSession().replaceAll(CREDENTIAL, found),
	);

	await collectTraces(sessions, out, CREDENTIAL);
	await redactOutput(out, CREDENTIAL);

	const result = await readFile(path.join(out, "result.json"), "utf8");
	assert.ok(!result.includes(CREDENTIAL), "the result carries the attempt credential");
	assert.ok(!result.includes(found), "the result carries a signed token");
	assert.deepEqual(JSON.parse(result), {
		summary: "a tool printed [attempt-credential] and [credential]",
	});
	const session = await readFile(path.join(out, "traces", "0001.jsonl"), "utf8");
	assert.ok(!session.includes(found), "a session carries a signed token");
});

void test("copies whole native sessions without the attempt credential and summarizes them without session prose", async (context) => {
	const { sessions, out } = await collected(context);
	const native = nativeSession();
	await writeFile(
		path.join(sessions, "2026-10-09_s1.jsonl"),
		`${native}{"type":"message","id":"torn`,
	);
	await writeFile(path.join(out, "traces", "planted.jsonl"), "written in the sandbox");

	await collectTraces(sessions, out, CREDENTIAL);

	const copiedFiles = await readdir(path.join(out, "traces"));
	assert.deepEqual(copiedFiles.toSorted(), ["0001.jsonl", "manifest.json"]);
	const copy = await readFile(path.join(out, "traces", "0001.jsonl"), "utf8");
	assert.equal(copy, native.replaceAll(CREDENTIAL, "[attempt-credential]"));
	assert.ok(!copy.includes(CREDENTIAL));
	assert.ok(copy.includes('"type":"compaction"') && copy.includes('"role":"toolResult"'));
	const text = await readFile(path.join(out, "traces", "manifest.json"), "utf8");
	const manifest = traceManifest(text);
	assert.equal(manifest.sessionScanTruncated, false);
	assert.deepEqual(manifest.sessions, [
		{
			file: "0001.jsonl",
			bytes: Buffer.byteLength(native) + '{"type":"message","id":"torn'.length,
			redacted: true,
			partialLineDropped: true,
			omitted: null,
			summary: {
				phase: "practice",
				practiceVersionId: "9007199254740993",
				entries: 6,
				assistantCalls: 1,
				stopReasons: { toolUse: 1 },
				usage: { input: 100, output: 20, cacheRead: 5, cacheWrite: 1 },
				toolCalls: { read: 1, other: 1, upsert_problem: 1, remove_problem: 1, read_problem: 1 },
				toolErrors: 1,
				compactions: 1,
				modelFailures: {},
				lastModelFailureAt: null,
				finalModelFailure: null,
				unattributedModelFailures: 0,
				// A message without a call span is not timed, never timed as zero.
				modelCallTiming: {
					timedCalls: 0,
					respondedCalls: 0,
					elapsedMs: 0,
					failedElapsedMs: 0,
					maxElapsedMs: 0,
					responseMs: 0,
				},
			},
		},
	]);
	for (const words of [...PERSONAL, CREDENTIAL]) {
		assert.ok(!text.includes(words), `the manifest carries ${words}`);
	}
	assert.equal(await readFile(path.join(out, "result.json"), "utf8"), "{}");
});

void test("retains only current canonical SQL-long version strings from native session bindings", async (context) => {
	for (const { binding, expected } of [
		{ binding: { practiceVersionId: "1" }, expected: "1" },
		{ binding: { practiceVersionId: "9007199254740993" }, expected: "9007199254740993" },
		{ binding: { practiceVersionId: "9223372036854775807" }, expected: "9223372036854775807" },
		{ binding: {}, expected: null },
		{ binding: { practiceRevisionId: 12 }, expected: null },
		{ binding: { practiceVersionId: null }, expected: null },
		{ binding: { practiceVersionId: 12 }, expected: null },
		...[
			"0",
			"01",
			"-1",
			"+1",
			"1.5",
			"1e3",
			" 12",
			"12\n",
			"9223372036854775808",
			"100000000000000000000",
			"Jane Roe",
		].map((practiceVersionId) => ({ binding: { practiceVersionId }, expected: null })),
	]) {
		const { sessions, out } = await collected(context);
		await writeFile(path.join(sessions, "session.jsonl"), nativeSession(binding));
		await collectTraces(sessions, out, CREDENTIAL);
		const text = await readFile(path.join(out, "traces", "manifest.json"), "utf8");
		const { summary } = omission(traceManifest(text).sessions[0]);
		assert.ok(typeof summary === "object" && summary !== null && "practiceVersionId" in summary);
		assert.equal(summary.practiceVersionId, expected);
		assert.ok(!("practiceRevisionId" in summary));
		for (const words of [...PERSONAL, CREDENTIAL]) {
			assert.ok(!text.includes(words), `the manifest carries ${words}`);
		}
	}
});

/** A native assistant message that failed, as the adapter wrote it, with text that must never be kept. */
function failedCall(id: string, stopReason: string, diagnostics: unknown): string {
	return JSON.stringify({
		type: "message",
		id,
		parentId: null,
		timestamp: "2026-10-09T12:00:00.000Z",
		message: {
			role: "assistant",
			content: [],
			api: "openai-completions",
			provider: "hephaestus",
			model: "m",
			usage: { input: 1, output: 0, cacheRead: 0, cacheWrite: 0, totalTokens: 1 },
			stopReason,
			errorMessage: `503 ${CREDENTIAL}`,
			diagnostics,
			timestamp: 0,
		},
	});
}

const span = (details: unknown) => ({
	type: "openai_completions_call",
	timestamp: 1_760_000_000_000,
	details,
});

const timing = (timed: number, responded: number, elapsed: number, response: number) => ({
	timedCalls: timed,
	respondedCalls: responded,
	elapsedMs: elapsed,
	failedElapsedMs: timed === 0 ? 0 : 1200,
	maxElapsedMs: timed === 0 ? 0 : 1200,
	responseMs: response,
});

void test("keeps only the adapter's closed failure facts, and clears the final failure after a success", async (context) => {
	const { sessions, out } = await collected(context);
	const header = JSON.stringify({
		type: "session",
		version: 3,
		id: "s1",
		timestamp: "2026-10-09T12:00:00.000Z",
		cwd: "/workspace",
	});

	// The request got no response: a span without a response time.
	const safe = [
		{
			type: "openai_completions_failure",
			timestamp: 1_760_000_000_000,
			details: { kind: "HTTP_ERROR", phase: "request", status: 503 },
		},
		span({ elapsedMs: 1200 }),
	];
	const malicious = [
		{
			type: "openai_completions_failure",
			timestamp: "now",
			error: { message: CREDENTIAL, stack: CREDENTIAL },
			details: { kind: CREDENTIAL, phase: CREDENTIAL, status: 200, body: CREDENTIAL },
		},
		span({ elapsedMs: -1, responseMs: CREDENTIAL }),
	];
	// The adapter itself stated UNKNOWN: attributed, though its cause is not known.
	const stated = [
		{ type: "openai_completions_failure", timestamp: 1, details: { kind: "UNKNOWN" } },
	];
	const success = failedCall("e3", "stop", [span({ elapsedMs: 900, responseMs: 300 })]);
	await writeFile(
		path.join(sessions, "a.jsonl"),
		`${[header, failedCall("e1", "error", safe), failedCall("e2", "aborted", malicious), failedCall("e4", "error", stated)].join("\n")}\n`,
	);
	await writeFile(
		path.join(sessions, "b.jsonl"),
		`${[header, failedCall("e1", "error", safe), success].join("\n")}\n`,
	);
	// A failure from before call spans, or from another protocol: no diagnostic at all.
	await writeFile(
		path.join(sessions, "c.jsonl"),
		`${[header, failedCall("e1", "error", undefined)].join("\n")}\n`,
	);
	// The Responses adapter's own names: a failed terminal event after the response, then an unowned kind.
	const responses = [
		{
			type: "openai_responses_failure",
			timestamp: 1_760_000_000_000,
			details: { kind: "RESPONSE_FAILED", phase: "response_body" },
		},
		{ ...span({ elapsedMs: 1200, responseMs: 200 }), type: "openai_responses_call" },
	];
	const unowned = [
		{ type: "openai_responses_failure", timestamp: 2, details: { kind: CREDENTIAL } },
	];
	await writeFile(
		path.join(sessions, "d.jsonl"),
		`${[header, failedCall("e1", "error", responses), failedCall("e2", "error", unowned)].join("\n")}\n`,
	);
	await collectTraces(sessions, out, CREDENTIAL);
	const text = await readFile(path.join(out, "traces", "manifest.json"), "utf8");
	assert.ok(!text.includes(CREDENTIAL));
	const summaries = traceManifest(text).sessions.map((session) => omission(session).summary);

	const none = { phase: null, status: null, at: null };
	assert.deepEqual(
		summaries.map((summary) => {
			assert.ok(typeof summary === "object" && summary !== null);
			return [
				"modelFailures",
				"lastModelFailureAt",
				"finalModelFailure",
				"unattributedModelFailures",
				"modelCallTiming",
			].map((key): unknown => Reflect.get(summary, key));
		}),
		[
			[
				{ HTTP_ERROR: 1, UNKNOWN: 2 },
				1,
				{ kind: "UNKNOWN", source: "ADAPTER", ...none, at: 1 },
				1,
				timing(1, 0, 1200, 0),
			],
			[{ HTTP_ERROR: 1 }, 1_760_000_000_000, null, 0, timing(2, 1, 2100, 300)],
			[
				{ UNKNOWN: 1 },
				null,
				{ kind: "UNKNOWN", source: "MISSING", ...none },
				1,
				timing(0, 0, 0, 0),
			],
			[
				{ RESPONSE_FAILED: 1, UNKNOWN: 1 },
				1_760_000_000_000,
				{ kind: "UNKNOWN", source: "INVALID", ...none },
				1,
				timing(1, 1, 1200, 200),
			],
		],
	);
});

void test("collects native HTTP status and call spans without provider text", async (context) => {
	const { sessions, out } = await collected(context);
	await writeFile(
		path.join(sessions, "native.jsonl"),
		`${failedCall("native", "error", [
			{
				type: "anthropic_messages_failure",
				timestamp: 1_760_000_000_000,
				details: { kind: "HTTP_ERROR", phase: "request", status: 529, body: CREDENTIAL },
			},
			{
				type: "anthropic_messages_call",
				timestamp: 1_760_000_000_000,
				details: { elapsedMs: 1200 },
			},
		])}\n`,
	);
	await collectTraces(sessions, out, CREDENTIAL);
	const text = await readFile(path.join(out, "traces", "manifest.json"), "utf8");
	assert.ok(!text.includes(CREDENTIAL));
	const [entry] = traceManifest(text).sessions;
	const { summary } = omission(entry);
	assert.ok(typeof summary === "object" && summary !== null);
	assert.deepEqual(Reflect.get(summary, "finalModelFailure"), {
		kind: "HTTP_ERROR",
		source: "ADAPTER",
		phase: "request",
		status: 529,
		at: 1_760_000_000_000,
	});
	assert.deepEqual(Reflect.get(summary, "modelFailures"), { HTTP_ERROR: 1 });
	assert.deepEqual(Reflect.get(summary, "modelCallTiming"), timing(1, 0, 1200, 0));
});

void test("leaves an overflowing call untimed without changing prior session totals", async (context) => {
	const { sessions, out } = await collected(context);
	const details = { elapsedMs: Number.MAX_SAFE_INTEGER, responseMs: Number.MAX_SAFE_INTEGER };
	await writeFile(
		path.join(sessions, "overflow.jsonl"),
		`${[
			failedCall("e1", "error", [span(details)]),
			failedCall("e2", "error", [span({ elapsedMs: 1, responseMs: 1 })]),
		].join("\n")}\n`,
	);
	await collectTraces(sessions, out, CREDENTIAL);
	const manifest = traceManifest(await readFile(path.join(out, "traces", "manifest.json"), "utf8"));
	const [entry] = manifest.sessions;
	const { summary } = omission(entry);
	assert.ok(typeof summary === "object" && summary !== null);
	assert.equal(Reflect.get(summary, "assistantCalls"), 2);
	assert.deepEqual(Reflect.get(summary, "modelCallTiming"), {
		timedCalls: 1,
		respondedCalls: 1,
		elapsedMs: Number.MAX_SAFE_INTEGER,
		failedElapsedMs: Number.MAX_SAFE_INTEGER,
		maxElapsedMs: Number.MAX_SAFE_INTEGER,
		responseMs: Number.MAX_SAFE_INTEGER,
	});
});

void test("omits a session past the per-file bound and keeps nothing when the result leaves no room", async (context) => {
	const { sessions, out } = await collected(context);
	await writeFile(path.join(sessions, "large.jsonl"), Buffer.alloc(2 * 1024 * 1024 + 1, 0x0a));
	await collectTraces(sessions, out, CREDENTIAL);
	const manifest = traceManifest(await readFile(path.join(out, "traces", "manifest.json"), "utf8"));
	assert.deepEqual(manifest.sessions.map(omission), [
		{ file: null, omitted: "oversize", summary: null },
	]);

	await writeFile(path.join(out, "observations.json"), Buffer.alloc(49 * 1024 * 1024, 0x20));
	await collectTraces(sessions, out, CREDENTIAL);
	const resultFiles = await readdir(out);
	assert.deepEqual(resultFiles.toSorted(), ["observations.json", "result.json"]);
});

void test("bounds session traversal and reports an incomplete scan without counting unseen entries", async (context) => {
	const { sessions, out } = await collected(context);
	await Promise.all(
		Array.from({ length: 1001 }, async (_, index) =>
			writeFile(path.join(sessions, `${index}.jsonl`), ""),
		),
	);
	await collectTraces(sessions, out, CREDENTIAL);
	const manifest = traceManifest(await readFile(path.join(out, "traces", "manifest.json"), "utf8"));
	assert.equal(manifest.sessionScanTruncated, true);
	assert.equal(manifest.sessions.length, 1000);
});

void test("marks an absent or linked session root as incomplete instead of a complete empty session set", async (context) => {
	const { sessions, out } = await collected(context);
	await collectTraces(sessions, out, CREDENTIAL);
	const empty = traceManifest(await readFile(path.join(out, "traces", "manifest.json"), "utf8"));
	assert.equal(empty.sessionScanTruncated, false);
	assert.deepEqual(empty.sessions, []);
	await rm(sessions, { recursive: true });
	await collectTraces(sessions, out, CREDENTIAL);
	const absent = traceManifest(await readFile(path.join(out, "traces", "manifest.json"), "utf8"));
	assert.equal(absent.sessionScanTruncated, true);
	const elsewhere = path.join(path.dirname(sessions), "elsewhere");
	await mkdir(elsewhere);
	await writeFile(path.join(elsewhere, "private.jsonl"), nativeSession());
	await symlink(elsewhere, sessions);
	await collectTraces(sessions, out, CREDENTIAL);
	const linked = traceManifest(await readFile(path.join(out, "traces", "manifest.json"), "utf8"));
	assert.equal(linked.sessionScanTruncated, true);
	assert.deepEqual(linked.sessions, []);
	assert.deepEqual(await readdir(path.join(out, "traces")), ["manifest.json"]);
});

void test("does not add trace members when the result already occupies the archive entry budget", async (context) => {
	const { sessions, out } = await collected(context);
	await writeFile(path.join(sessions, "review.jsonl"), nativeSession());
	await Promise.all(
		Array.from({ length: 9998 }, async (_, index) => mkdir(path.join(out, `entry-${index}`))),
	);
	await collectTraces(sessions, out, CREDENTIAL);
	const names = await readdir(out);
	assert.equal(names.length, 9999);
	assert.ok(!names.includes("traces"));
	assert.equal(await readFile(path.join(out, "result.json"), "utf8"), "{}");
});

for (const scenario of [
	{ name: "uploads and confirms the result", status: 204 },
	{
		name: "accepts an already committed result",
		status: 409,
		converged: true,
	},
	{
		name: "rejects a non-owning worker conflict",
		status: 409,
		expectedError: "Result upload was not confirmed: 409",
	},
	{
		name: "rejects a different admitted result",
		status: 409,
		expectedError: "Result upload was not confirmed: 409",
		wrongDigest: true,
	},
	{
		name: "rejects an unconfirmed successful upload",
		status: 204,
		expectedError: "Result upload was not confirmed: 204",
		wrongDigest: true,
	},
	{
		name: "does not retry a refused archive",
		status: 422,
		expectedError: "Result upload refused: 422",
	},
]) {
	void test(scenario.name, async (context) => {
		const directory = await mkdtemp(path.join(tmpdir(), "gateway-upload-"));
		const requests: {
			method: string | undefined;
			authorization: string | undefined;
			contentType: string | undefined;
			contentDigest: string | string[] | undefined;
			length: string | undefined;
			body: Buffer;
		}[] = [];
		const server = createServer((request, response) => {
			// Another local process can probe a newly opened port. Only the upload counts.
			if (request.url !== "/result") {
				response.writeHead(404).end();
				return;
			}
			const chunks: Buffer[] = [];
			request.on("data", (chunk: Buffer) => {
				chunks.push(chunk);
			});
			request.on("end", () => {
				const { status } = scenario;
				requests.push({
					method: request.method,
					authorization: request.headers.authorization,
					contentType: request.headers["content-type"],
					contentDigest: request.headers["content-digest"],
					length: request.headers["content-length"],
					body: Buffer.concat(chunks),
				});
				response.statusCode = status;
				if (
					status === 204 ||
					(status === 409 && ("converged" in scenario || "wrongDigest" in scenario))
				) {
					response.setHeader(
						"ETag",
						`"${createHash("sha256")
							.update("wrongDigest" in scenario ? "other" : Buffer.concat(chunks))
							.digest("hex")}"`,
					);
				}
				response.end();
			});
		});
		try {
			await writeFile(path.join(directory, "observations.json"), "{}");
			const archive = path.join(directory, "result.tar");
			execFileSync("tar", ["-cf", archive, "-C", directory, "observations.json"]);
			const bytes = await readFile(archive);
			server.listen(0, "127.0.0.1");
			await once(server, "listening");
			const address = server.address();
			assert.ok(address !== null && typeof address !== "string");
			const endpoint = new URL(`http://127.0.0.1:${address.port}/result`);
			context.diagnostic(endpoint.href);
			const uploaded = upload(endpoint, "test-credential", archive);
			if ("expectedError" in scenario) {
				await assert.rejects(uploaded, { message: scenario.expectedError });
			} else {
				await uploaded;
			}
			assert.equal(requests.length, 1);
			for (const request of requests) {
				assert.equal(request.method, "POST");
				assert.equal(request.authorization, "Bearer test-credential");
				assert.equal(request.contentType, "application/x-tar");
				assert.equal(
					request.contentDigest,
					`sha-256=:${createHash("sha256").update(bytes).digest("base64")}:`,
				);
				assert.equal(request.length, String(bytes.length));
				assert.deepEqual(request.body, bytes);
			}
		} finally {
			const closed = once(server, "close");
			server.close();
			server.closeAllConnections();
			await closed;
			await rm(directory, { recursive: true, force: true });
		}
	});
}

for (const scenario of [
	{ name: "retries an unfinished upload", first: 503, expires: false },
	{ name: "waits out a limit of the gateway", first: 429, expires: false },
	{ name: "retries a disconnected response", first: null, expires: false },
	{ name: "stops retries at the upload deadline", first: 503, expires: true },
]) {
	void test(scenario.name, async (context) => {
		const directory = await mkdtemp(path.join(tmpdir(), "gateway-retry-"));
		context.after(async () => rm(directory, { recursive: true, force: true }));
		const archive = path.join(directory, "result.tar");
		const bytes = Buffer.from("test archive");
		await writeFile(archive, bytes);
		const digest = createHash("sha256").update(bytes).digest();
		const requests: { method: string | undefined; headers: Headers; body: Buffer }[] = [];
		const responses = [scenario.first, scenario.expires ? scenario.first : 204];
		let exhausted = false;
		let now = 0;
		context.mock.method(Date, "now", () => now);
		// Advance protocol time at backoff; archive I/O and host scheduling consume no deadline.
		context.mock.method(timers, "setTimeout", async (delay = 0) => {
			now += delay;
		});
		context.mock.method(globalThis, "fetch", async (_url: unknown, init?: RequestInit) => {
			const status = responses.shift();
			if (status === undefined) {
				exhausted = true;
				// A permanent refusal ends upload's retry loop; throwing here would be retried.
				return new Response(null, { status: 422 });
			}
			assert.ok(init?.body instanceof Blob);
			requests.push({
				method: init.method,
				headers: new Headers(init.headers),
				body: Buffer.from(await init.body.arrayBuffer()),
			});
			if (status === null) {
				throw new TypeError("Disconnected response");
			}
			if (status !== 204) {
				return new Response(null, { status });
			}
			return new Response(null, { status: 204, headers: { ETag: `"${digest.toString("hex")}"` } });
		});
		syncBuiltinESMExports();
		try {
			const uploaded = upload(
				new URL("http://gateway.test/result"),
				"test-credential",
				archive,
				1000,
			);
			if (scenario.expires) {
				await assert.rejects(uploaded, { message: "Result upload deadline expired" });
			} else {
				await uploaded;
			}
			assert.equal(requests.length, 2);
			for (const request of requests) {
				assert.equal(request.method, "POST");
				assert.equal(request.headers.get("Authorization"), "Bearer test-credential");
				assert.equal(request.headers.get("Content-Type"), "application/x-tar");
				assert.equal(
					request.headers.get("Content-Digest"),
					`sha-256=:${digest.toString("base64")}:`,
				);
				assert.deepEqual(request.body, bytes);
			}
		} finally {
			context.mock.restoreAll();
			syncBuiltinESMExports();
			assert.equal(exhausted, false, "Upload retry fixture exhausted its responses");
		}
	});
}
