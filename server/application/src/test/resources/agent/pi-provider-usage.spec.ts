import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { once } from "node:events";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { createServer, type ServerResponse } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";

import {
	createReadToolDefinition,
	ModelRuntime,
	SessionManager,
} from "@earendil-works/pi-coding-agent";

import {
	ATTEMPT_ENDED,
	modelFailure,
	refusesAttempt,
	stopIfAttemptRefused,
} from "../../../main/resources/agent/pi-model-failure.ts";
import { registerHephaestusProvider } from "../../../main/resources/agent/pi-provider.ts";
import {
	addAssistantUsage,
	extractUsageFromSession,
	newUsageLedger,
} from "../../../main/resources/agent/pi-runner-usage.ts";

type Protocol = "openai-completions" | "openai-responses";
type ChatProtocol = Protocol | "anthropic-messages";

type Raw = Record<string, unknown>;

function send(response: ServerResponse, events: unknown[]): void {
	response.writeHead(200, { "content-type": "text/event-stream" });
	for (const event of events) {
		response.write(`data: ${JSON.stringify(event)}\n\n`);
	}
	response.end("data: [DONE]\n\n");
}

/** Usage on 100 inclusive prompt tokens and 7 output tokens, in the protocol's own field names. */
function usageOf(protocol: Protocol, details: Raw | null, reasoning?: number): Raw {
	const completions = protocol === "openai-completions";
	return {
		[completions ? "prompt_tokens" : "input_tokens"]: 100,
		[completions ? "completion_tokens" : "output_tokens"]: 7,
		total_tokens: 107,
		...(details === null
			? {}
			: { [completions ? "prompt_tokens_details" : "input_tokens_details"]: details }),
		...(reasoning === undefined
			? {}
			: {
					[completions ? "completion_tokens_details" : "output_tokens_details"]: {
						reasoning_tokens: reasoning,
					},
				}),
	};
}

/** The text "ok", then each usage block in turn; the last stops the reply when it is incomplete. */
function reply(protocol: Protocol, usages: Raw[], incomplete: boolean): unknown[] {
	if (protocol === "openai-completions") {
		const chunk = { id: "c", object: "chat.completion.chunk", created: 0, model: "gpt-5" };
		return [
			{ ...chunk, choices: [{ index: 0, delta: { role: "assistant", content: "ok" } }] },
			{
				...chunk,
				choices: [{ index: 0, delta: {}, finish_reason: incomplete ? "length" : "stop" }],
			},
			...usages.map((usage) => ({ ...chunk, choices: [], usage })),
		];
	}
	const item = { id: "m", type: "message", role: "assistant", status: "completed" };
	const part = { type: "output_text", text: "ok", annotations: [] };
	const done = {
		id: "r",
		status: incomplete ? "incomplete" : "completed",
		...(incomplete ? { incomplete_details: { reason: "max_output_tokens" } } : {}),
		output: [{ ...item, content: [part] }],
		...(usages.length === 0 ? {} : { usage: usages.at(-1) }),
	};
	return [
		{ type: "response.created", response: { id: "r", status: "in_progress", output: [] } },
		{ type: "response.output_item.added", output_index: 0, item: { ...item, content: [] } },
		{
			type: "response.content_part.added",
			item_id: "m",
			output_index: 0,
			content_index: 0,
			part: { ...part, text: "" },
		},
		{
			type: "response.output_text.delta",
			item_id: "m",
			output_index: 0,
			content_index: 0,
			delta: "ok",
		},
		{ type: "response.output_item.done", output_index: 0, item: { ...item, content: [part] } },
		{ type: incomplete ? "response.incomplete" : "response.completed", response: done },
	];
}

async function complete(protocol: Protocol, usages: Raw[], incomplete = false) {
	return completeWith(protocol, (response) => send(response, reply(protocol, usages, incomplete)));
}

type Context = Parameters<ModelRuntime["completeSimple"]>[1];

/** One completion of `modelId` with `tools` against a local server that answers with `respond`. */
async function completeWith(
	protocol: ChatProtocol,
	respond: (response: ServerResponse) => void,
	options?: Parameters<ModelRuntime["completeSimple"]>[2],
	{ modelId = "gpt-5", tools }: { modelId?: string; tools?: Context["tools"] } = {},
) {
	const server = createServer((request, response) => {
		// Another local process can probe a newly opened port. Only the provider call counts.
		if (request.method !== "POST") {
			response.writeHead(404).end();
			return;
		}
		request.resume();
		request.on("end", () => respond(response));
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const dir = mkdtempSync(path.join(tmpdir(), "pi-usage-"));
	const token = process.env.LLM_PROXY_TOKEN;
	try {
		const address = server.address();
		if (address === null || typeof address === "string") {
			throw new Error("no port");
		}
		const runtime = await ModelRuntime.create({
			authPath: path.join(dir, "auth.json"),
			modelsPath: path.join(dir, "models.json"),
			allowModelNetwork: false,
		});
		assert.ok(
			registerHephaestusProvider(
				runtime,
				{ apiProtocol: protocol, modelId },
				{ LLM_PROXY_URL: `http://127.0.0.1:${String(address.port)}/v1`, LLM_PROXY_TOKEN: "t" },
			),
		);
		const model = runtime.getModel("hephaestus", modelId);
		assert.ok(model);
		process.env.LLM_PROXY_TOKEN = "t";
		return await runtime.completeSimple(
			model,
			{
				messages: [{ role: "user", content: "hi", timestamp: Date.now() }],
				...(tools === undefined ? {} : { tools }),
			},
			options,
		);
	} finally {
		if (token === undefined) {
			delete process.env.LLM_PROXY_TOKEN;
		} else {
			process.env.LLM_PROXY_TOKEN = token;
		}
		rmSync(dir, { recursive: true, force: true });
		server.closeAllConnections();
		await server[Symbol.asyncDispose]();
	}
}

type Message = Awaited<ReturnType<typeof complete>>;
interface Buckets {
	input: number;
	cacheRead: number;
	cacheWrite: number;
	output: number;
	reasoning?: number;
}

/** The reply text is kept, and the emitted usage, the stream ledger and the message walk agree. */
function assertRecorded(message: Message, expected: Buckets | null): void {
	assert.deepEqual(
		message.content.filter((block) => block.type === "text").map((block) => block.text),
		["ok"],
	);
	const { input, cacheRead, cacheWrite, output, reasoning } = message.usage;
	const none = { input: 0, cacheRead: 0, cacheWrite: 0, output: 0 };
	assert.deepEqual(
		{ input, cacheRead, cacheWrite, output },
		expected === null
			? none
			: {
					input: expected.input,
					cacheRead: expected.cacheRead,
					cacheWrite: expected.cacheWrite,
					output: expected.output,
				},
	);
	assert.equal(message.usage.totalTokens, input + cacheRead + cacheWrite + output);
	if (expected?.reasoning !== undefined) {
		assert.equal(reasoning, expected.reasoning);
	}
	const ledger = newUsageLedger();
	addAssistantUsage(ledger, message);
	for (const stored of [
		extractUsageFromSession({ messages: [message] }, ledger),
		extractUsageFromSession({ messages: [message] }),
	]) {
		assert.deepEqual(
			[
				stored.inputTokens,
				stored.cacheReadTokens,
				stored.cacheWriteTokens,
				stored.outputTokens,
				stored.reasoningTokens,
			],
			[input, cacheRead, cacheWrite, output, reasoning ?? 0],
		);
	}
}

const COUNTED: [string, Raw | null, Buckets][] = [
	[
		"the documented cache-write field",
		{ cached_tokens: 20, cache_write_tokens: 30 },
		{ input: 50, cacheRead: 20, cacheWrite: 30, output: 7 },
	],
	[
		"the proxy alias",
		{ cached_tokens: 20, created_cache_tokens: 30 },
		{ input: 50, cacheRead: 20, cacheWrite: 30, output: 7 },
	],
	[
		"equal cache-write fields",
		{ cached_tokens: 20, cache_write_tokens: 30, created_cache_tokens: 30 },
		{ input: 50, cacheRead: 20, cacheWrite: 30, output: 7 },
	],
	[
		"cache reads alone",
		{ cached_tokens: 20, cache_write_tokens: null },
		{ input: 80, cacheRead: 20, cacheWrite: 0, output: 7 },
	],
	["no details", null, { input: 100, cacheRead: 0, cacheWrite: 0, output: 7 }],
];

const UNUSABLE: [string, Raw | null][] = [
	[
		"conflicting cache-write fields",
		{ cached_tokens: 20, cache_write_tokens: 30, created_cache_tokens: 45 },
	],
	[
		"an invalid documented field beside a valid alias",
		{ cached_tokens: 20, cache_write_tokens: -3, created_cache_tokens: 30 },
	],
	["a fractional alias", { cached_tokens: 20, created_cache_tokens: 1.5 }],
	["a cache read reported as text", { cached_tokens: "20" }],
	["cache details above the inclusive input", { cached_tokens: 80, cache_write_tokens: 30 }],
];

for (const protocol of ["openai-completions", "openai-responses"] as const) {
	for (const [name, details, expected] of COUNTED) {
		void test(`${protocol} counts ${name} once`, async () => {
			assertRecorded(await complete(protocol, [usageOf(protocol, details)]), expected);
		});
	}

	for (const [name, details] of UNUSABLE) {
		void test(`${protocol} keeps the reply but records no usage for ${name}`, async () => {
			const message = await complete(protocol, [usageOf(protocol, details)]);
			assert.equal(message.stopReason, "stop");
			assertRecorded(message, null);
		});
	}

	void test(`${protocol} keeps reasoning as part of output`, async () => {
		assertRecorded(await complete(protocol, [usageOf(protocol, null, 3)]), {
			input: 100,
			cacheRead: 0,
			cacheWrite: 0,
			output: 7,
			reasoning: 3,
		});
	});

	void test(`${protocol} records no usage when the reply reports none`, async () => {
		assertRecorded(await complete(protocol, []), null);
	});

	void test(`${protocol} persists the normalized message through the native session manager`, async () => {
		const message = await complete(protocol, [
			usageOf(protocol, { cached_tokens: 20, created_cache_tokens: 30 }),
		]);
		const dir = mkdtempSync(path.join(tmpdir(), "pi-session-usage-"));
		try {
			const session = SessionManager.create(dir, dir);
			session.appendMessage(message);
			const file = session.getSessionFile();
			assert.ok(file !== undefined && file !== "");
			const reopened = SessionManager.open(file);
			const entry = reopened.getEntries().find((row) => row.type === "message");
			assert.ok(entry?.type === "message" && entry.message.role === "assistant");
			assert.deepEqual(entry.message.usage, message.usage);
			assertRecorded(entry.message, { input: 50, cacheRead: 20, cacheWrite: 30, output: 7 });
		} finally {
			rmSync(dir, { recursive: true, force: true });
		}
	});

	for (const invalid of [-1, 1.5, 2_147_483_648, "100"]) {
		void test(`${protocol} preserves text with an invalid inclusive input ${String(invalid)}`, async () => {
			const usage = usageOf(protocol, null);
			usage[protocol === "openai-completions" ? "prompt_tokens" : "input_tokens"] = invalid;
			assertRecorded(await complete(protocol, [usage]), null);
		});
	}

	void test(`${protocol} counts the usage of an incomplete reply`, async () => {
		const message = await complete(
			protocol,
			[usageOf(protocol, { cached_tokens: 20, created_cache_tokens: 30 })],
			true,
		);
		assert.equal(message.stopReason, "length");
		assertRecorded(message, { input: 50, cacheRead: 20, cacheWrite: 30, output: 7 });
	});
}

void test("openai-completions keeps earlier valid usage when a later usage block is unusable", async () => {
	const protocol = "openai-completions";
	const message = await complete(protocol, [
		usageOf(protocol, { cached_tokens: 20, created_cache_tokens: 30 }),
		usageOf(protocol, { cached_tokens: 20, cache_write_tokens: 30, created_cache_tokens: 45 }),
	]);
	assertRecorded(message, { input: 50, cacheRead: 20, cacheWrite: 30, output: 7 });
});

const COMPLETIONS_READS: [string, Raw, number][] = [
	["cache-hit fallback", { prompt_cache_hit_tokens: 20 }, 20],
	["top-level fallback", { cached_tokens: 20 }, 20],
	[
		"nested precedence",
		{
			prompt_cache_hit_tokens: 40,
			cached_tokens: 50,
			prompt_tokens_details: { cached_tokens: 20, created_cache_tokens: 30 },
		},
		20,
	],
	["cache-hit precedence", { prompt_cache_hit_tokens: 20, cached_tokens: 40 }, 20],
];

for (const [name, fields, read] of COMPLETIONS_READS) {
	void test(`openai-completions retains native ${name} with cache writes`, async () => {
		const usage = { ...usageOf("openai-completions", { created_cache_tokens: 30 }), ...fields };
		assertRecorded(await complete("openai-completions", [usage]), {
			input: 100 - read - 30,
			cacheRead: read,
			cacheWrite: 30,
			output: 7,
		});
	});
}

void test("openai-completions does not replace an invalid selected cache-hit field with a lower-priority field", async () => {
	const usage = {
		...usageOf("openai-completions", null),
		prompt_cache_hit_tokens: 1.5,
		cached_tokens: 20,
	};
	assertRecorded(await complete("openai-completions", [usage]), null);
});

void test("openai-responses ignores completions-only read fields", async () => {
	const usage = {
		...usageOf("openai-responses", { created_cache_tokens: 30 }),
		prompt_cache_hit_tokens: 20,
		cached_tokens: 20,
	};
	assertRecorded(await complete("openai-responses", [usage]), {
		input: 70,
		cacheRead: 0,
		cacheWrite: 30,
		output: 7,
	});
});

for (const total of [undefined, 999]) {
	void test(`openai-responses derives conserved totals when redundant total_tokens is ${String(total)}`, async () => {
		const usage = usageOf("openai-responses", { cached_tokens: 20, created_cache_tokens: 30 });
		usage.total_tokens = total;
		const message = await complete("openai-responses", [usage]);
		assertRecorded(message, { input: 50, cacheRead: 20, cacheWrite: 30, output: 7 });
		assert.equal(message.usage.totalTokens, 107);
	});
}

const SECRET = "sk-diagnostic-secret";

/** The diagnostic name prefix each patched protocol owns. */
const DIAGNOSTIC: Record<ChatProtocol, string> = {
	"openai-completions": "openai_completions",
	"openai-responses": "openai_responses",
	"anthropic-messages": "anthropic_messages",
};

/** The call's monotonic span: whole milliseconds only, with a response time only when the response arrived. */
function assertCall(
	message: Message,
	responded: boolean,
	protocol: ChatProtocol = "openai-completions",
): { elapsedMs: number; responseMs?: number } {
	const call = message.diagnostics?.find(
		(diagnostic) => diagnostic.type === `${DIAGNOSTIC[protocol]}_call`,
	);
	assert.ok(call);
	assert.equal(call.error, undefined);
	const details: unknown = call.details;
	assert.ok(typeof details === "object" && details !== null);
	const elapsedMs: unknown = Reflect.get(details, "elapsedMs");
	const responseMs: unknown = Reflect.get(details, "responseMs");
	assert.deepEqual(Object.keys(details), responded ? ["elapsedMs", "responseMs"] : ["elapsedMs"]);
	assert.ok(typeof elapsedMs === "number" && Number.isSafeInteger(elapsedMs) && elapsedMs >= 0);
	if (!responded) {
		return { elapsedMs };
	}
	assert.ok(typeof responseMs === "number" && Number.isSafeInteger(responseMs));
	assert.ok(responseMs >= 0 && responseMs <= elapsedMs);
	return { elapsedMs, responseMs };
}

/** The adapter's own failure diagnostic and call span, and that nothing the server sent reached any diagnostic. */
function assertFailure(
	message: Message,
	details: Raw,
	protocol: ChatProtocol = "openai-completions",
): void {
	assert.equal(message.stopReason, details.kind === "ABORTED" ? "aborted" : "error");
	assert.deepEqual(
		message.diagnostics?.map((diagnostic) => diagnostic.type),
		[`${DIAGNOSTIC[protocol]}_failure`, `${DIAGNOSTIC[protocol]}_call`],
	);
	const [diagnostic] = message.diagnostics ?? [];
	assert.ok(diagnostic);
	assert.equal(typeof diagnostic.timestamp, "number");
	assert.equal(diagnostic.error, undefined);
	assert.deepEqual(diagnostic.details, details);
	assertCall(message, details.phase === "response_body", protocol);
	assert.ok(!JSON.stringify(message.diagnostics).includes(SECRET));
}

void test("openai-completions records a server error as its native status, without the body", async () => {
	const message = await completeWith("openai-completions", (response) => {
		response.writeHead(500, { "content-type": "application/json", "x-should-retry": "false" });
		response.end(JSON.stringify({ error: { message: `upstream failed: ${SECRET}` } }));
	});
	assertFailure(message, { kind: "HTTP_ERROR", phase: "request", status: 500 });
});

void test("the native SDK does not retry the proxy's expired-work refusal", async () => {
	const proxySource = readFileSync(
		new URL(
			"../../../main/java/de/tum/cit/aet/hephaestus/aimodels/agent/proxy/LlmProxyService.java",
			import.meta.url,
		),
		"utf8",
	);
	const literal = /static final String WORK_TIME_OVER\s*=\s*(?<literal>"(?:[^"\\]|\\.)*");/u.exec(
		proxySource,
	)?.groups?.literal;
	assert.ok(
		literal !== undefined && literal.length > 0,
		"the proxy owns the expired-work response wording",
	);
	const workTimeOver: unknown = JSON.parse(literal);
	assert.ok(typeof workTimeOver === "string");
	let requests = 0;
	const message = await completeWith(
		"openai-completions",
		(response) => {
			requests += 1;
			response.writeHead(403, { "content-type": "text/plain" });
			response.end(workTimeOver);
		},
		{ maxRetries: 1 },
	);
	assertFailure(message, { kind: "HTTP_ERROR", phase: "request", status: 403 });
	assert.equal(message.errorMessage?.includes(workTimeOver), true);
	assert.equal(requests, 1);
	const native = spawnSync(
		process.execPath,
		[
			"--experimental-import-meta-resolve",
			"--input-type=module",
			"-e",
			`import assert from "node:assert/strict";
const sdk = import.meta.resolve("@earendil-works/pi-coding-agent");
const { isRetryableAssistantError } = await import(import.meta.resolve("@earendil-works/pi-ai", sdk));
const message = JSON.parse(process.argv[1]);
assert.equal(isRetryableAssistantError(message), false);
assert.equal(isRetryableAssistantError({ ...message, errorMessage: "504: Gateway timeout" }), true);
`,
			JSON.stringify(message),
		],
		{ encoding: "utf8", cwd: process.cwd() },
	);
	assert.equal(native.status, 0, native.stderr);
});

void test("the native SDK retries the proxy's stall errors", () => {
	const proxySource = readFileSync(
		new URL(
			"../../../main/java/de/tum/cit/aet/hephaestus/aimodels/agent/proxy/LlmProxyService.java",
			import.meta.url,
		),
		"utf8",
	);
	// A review's call that the proxy cut for silence runs again; a conversation host stops on the code first.
	const stalls = ["FIRST_BYTE_STALLED", "STREAM_STALLED"].map((name) => {
		const literal = new RegExp(
			`static final String ${name}\\s*=\\s*(?<literal>"(?:[^"\\\\]|\\\\.)*");`,
			"u",
		).exec(proxySource)?.groups?.literal;
		assert.ok(literal !== undefined, `the proxy owns the ${name} wording`);
		const wording: unknown = JSON.parse(literal);
		assert.ok(typeof wording === "string" && wording.includes("%d"));
		return `upstream_stalled: ${wording.replace("%d", "120")}`;
	});
	const native = spawnSync(
		process.execPath,
		[
			"--experimental-import-meta-resolve",
			"--input-type=module",
			"-e",
			`import assert from "node:assert/strict";
const sdk = import.meta.resolve("@earendil-works/pi-coding-agent");
const { isRetryableAssistantError } = await import(import.meta.resolve("@earendil-works/pi-ai", sdk));
for (const errorMessage of JSON.parse(process.argv[1])) {
	assert.equal(isRetryableAssistantError({ role: "assistant", stopReason: "error", errorMessage, content: [] }), true, errorMessage);
}
`,
			JSON.stringify(stalls),
		],
		{ encoding: "utf8", cwd: process.cwd() },
	);
	assert.equal(native.status, 0, native.stderr);
});

void test("openai-completions records a stream that ends without a finish reason", async () => {
	const chunk = { id: "c", object: "chat.completion.chunk", created: 0, model: "gpt-5" };
	const message = await completeWith("openai-completions", (response) =>
		send(response, [
			{ ...chunk, choices: [{ index: 0, delta: { role: "assistant", content: SECRET } }] },
		]),
	);
	assertFailure(message, { kind: "STREAM_INCOMPLETE", phase: "response_body" });
});

void test("openai-completions records an aborted call as aborted", async () => {
	const controller = new AbortController();
	const message = await completeWith(
		"openai-completions",
		(response) => {
			controller.abort();
			response.end();
		},
		{ signal: controller.signal, maxRetries: 0 },
	);
	assertFailure(message, { kind: "ABORTED", phase: "request" });
});

void test("openai-completions attaches only its call span to a completed call", async () => {
	const message = await complete("openai-completions", [usageOf("openai-completions", null)]);
	assert.equal(message.stopReason, "stop");
	assert.deepEqual(
		message.diagnostics?.map((diagnostic) => diagnostic.type),
		["openai_completions_call"],
	);
	assertCall(message, true);
});

void test("openai-completions times a call across an adapter request retry and wait", async () => {
	let requests = 0;
	const message = await completeWith(
		"openai-completions",
		(response) => {
			requests += 1;
			if (requests === 1) {
				response.writeHead(503, { "content-type": "application/json", "retry-after-ms": "80" });
				response.end(JSON.stringify({ error: { message: SECRET } }));
				return;
			}
			send(response, reply("openai-completions", [usageOf("openai-completions", null)], false));
		},
		{ maxRetries: 1 },
	);
	assert.equal(requests, 2);
	assert.equal(message.stopReason, "stop");
	const { responseMs } = assertCall(message, true);
	assert.ok(responseMs !== undefined && responseMs >= 80);
	assert.ok(!JSON.stringify(message.diagnostics).includes(SECRET));
});

void test("openai-completions keeps an error finish reason as an adapter condition, not provider text", async () => {
	const chunk = { id: "c", object: "chat.completion.chunk", created: 0, model: "gpt-5" };
	const message = await completeWith("openai-completions", (response) =>
		send(response, [{ ...chunk, choices: [{ index: 0, delta: {}, finish_reason: SECRET }] }]),
	);
	assertFailure(message, { kind: "FINISH_REASON_ERROR", phase: "response_body" });
});

void test("openai-completions distinguishes the native request timeout from an abort", async () => {
	const message = await completeWith("openai-completions", () => undefined, {
		timeoutMs: 150,
		maxRetries: 0,
	});
	assertFailure(message, { kind: "CONNECTION_TIMEOUT", phase: "request" });
});

void test("openai-completions retains a native connection error without an HTTP status", async () => {
	const message = await completeWith(
		"openai-completions",
		(response) => {
			response.destroy();
		},
		{
			maxRetries: 0,
		},
	);
	assertFailure(message, { kind: "CONNECTION_ERROR", phase: "request" });
});

/** A Responses stream that starts a message and then sends `terminal`, if any. */
function responsesUntil(terminal: unknown[]): unknown[] {
	return [
		{ type: "response.created", response: { id: "r", status: "in_progress", output: [] } },
		...terminal,
	];
}

void test("openai-responses attaches only its call span to a completed call", async () => {
	const message = await complete("openai-responses", [usageOf("openai-responses", null)]);
	assert.equal(message.stopReason, "stop");
	assert.deepEqual(
		message.diagnostics?.map((diagnostic) => diagnostic.type),
		["openai_responses_call"],
	);
	assertCall(message, true, "openai-responses");
});

void test("openai-responses records a server error as its native status, without the body", async () => {
	const message = await completeWith("openai-responses", (response) => {
		response.writeHead(500, { "content-type": "application/json", "x-should-retry": "false" });
		response.end(JSON.stringify({ error: { message: `upstream failed: ${SECRET}` } }));
	});
	assertFailure(message, { kind: "HTTP_ERROR", phase: "request", status: 500 }, "openai-responses");
});

const RESPONSES_TERMINALS: [string, unknown[], string][] = [
	[
		"a failed response",
		[
			{
				type: "response.failed",
				response: { id: "r", status: "failed", error: { code: "server_error", message: SECRET } },
			},
		],
		"RESPONSE_FAILED",
	],
	[
		"an incomplete response that is not an output limit",
		[
			{
				type: "response.incomplete",
				response: {
					id: "r",
					status: "incomplete",
					incomplete_details: { reason: "content_filter" },
					output: [],
				},
			},
		],
		"RESPONSE_STATUS_ERROR",
	],
	[
		"an error event",
		[{ type: "error", code: "server_error", message: SECRET }],
		"STREAM_ERROR_EVENT",
	],
	["a stream without a terminal event", [], "STREAM_INCOMPLETE"],
	[
		"a completed response with an unfinished tool call",
		[
			{
				type: "response.output_item.added",
				output_index: 0,
				item: {
					id: "tool",
					type: "function_call",
					call_id: "call",
					name: "read_file",
					arguments: '{"path":',
				},
			},
			{
				type: "response.completed",
				response: { id: "r", status: "completed", output: [] },
			},
		],
		"TOOL_CALL_INCOMPLETE",
	],
];

for (const [name, terminal, kind] of RESPONSES_TERMINALS) {
	void test(`openai-responses names ${name} by its own terminal branch, not provider text`, async () => {
		const message = await completeWith("openai-responses", (response) =>
			send(response, responsesUntil(terminal)),
		);
		assertFailure(message, { kind, phase: "response_body" }, "openai-responses");
	});
}

void test("openai-responses records abort, timeout and connection failures by the SDK's own classes", async () => {
	const controller = new AbortController();
	const aborted = await completeWith(
		"openai-responses",
		(response) => {
			controller.abort();
			response.end();
		},
		{ signal: controller.signal, maxRetries: 0 },
	);
	assertFailure(aborted, { kind: "ABORTED", phase: "request" }, "openai-responses");
	const timedOut = await completeWith("openai-responses", () => undefined, {
		timeoutMs: 150,
		maxRetries: 0,
	});
	assertFailure(timedOut, { kind: "CONNECTION_TIMEOUT", phase: "request" }, "openai-responses");
	const dropped = await completeWith(
		"openai-responses",
		(response) => {
			response.destroy();
		},
		{ maxRetries: 0 },
	);
	assertFailure(dropped, { kind: "CONNECTION_ERROR", phase: "request" }, "openai-responses");
});

void test("openai-responses times a call across an adapter request retry and wait", async () => {
	let requests = 0;
	const message = await completeWith(
		"openai-responses",
		(response) => {
			requests += 1;
			if (requests === 1) {
				response.writeHead(503, { "content-type": "application/json", "retry-after-ms": "80" });
				response.end(JSON.stringify({ error: { message: SECRET } }));
				return;
			}
			send(response, reply("openai-responses", [usageOf("openai-responses", null)], false));
		},
		{ maxRetries: 1 },
	);
	assert.equal(requests, 2);
	assert.equal(message.stopReason, "stop");
	const { responseMs } = assertCall(message, true, "openai-responses");
	assert.ok(responseMs !== undefined && responseMs >= 80);
	assert.ok(!JSON.stringify(message.diagnostics).includes(SECRET));
});

void test("the runner and the gateway share the text of the attempt-ended refusal", () => {
	const filterSource = readFileSync(
		new URL(
			"../../../main/java/de/tum/cit/aet/hephaestus/aimodels/agent/proxy/JobTokenAuthenticationFilter.java",
			import.meta.url,
		),
		"utf8",
	);
	const literal = /static final String ATTEMPT_ENDED\s*=\s*(?<literal>"(?:[^"\\]|\\.)*");/u.exec(
		filterSource,
	)?.groups?.literal;
	assert.ok(literal !== undefined, "the gateway owns the attempt-ended refusal");
	assert.equal(
		JSON.parse(literal),
		ATTEMPT_ENDED,
		"the runner must match the text the gateway writes",
	);
});

void test("classifies only the gateway's attempt-ended 409 as a refused attempt, not a provider's 401 or 409", async () => {
	for (const [status, body, refused] of [
		[409, ATTEMPT_ENDED, true],
		// The gateway's error advice wraps a refusal that a later check raised in a problem document.
		[409, JSON.stringify({ title: "Conflict", status: 409, detail: ATTEMPT_ENDED }), true],
		[409, "conflict", false],
		[401, "Incorrect API key provided", false],
		[401, ATTEMPT_ENDED, false],
		[403, "forbidden", false],
		[500, "boom", false],
	] as const) {
		const message = await completeWith(
			"openai-completions",
			(response) => {
				response.writeHead(status, { "content-type": "text/plain" });
				response.end(body);
			},
			{ maxRetries: 0 },
		);
		assert.equal(refusesAttempt(message), refused, `${status} ${body}`);
	}
});

void test("stops the runner on the gateway's refusal of a failed call, and only then", async () => {
	const refusedMessage = await completeWith(
		"openai-completions",
		(response) => {
			response.writeHead(409, { "content-type": "text/plain" });
			response.end(ATTEMPT_ENDED);
		},
		{ maxRetries: 0 },
	);
	const providerMessage = await completeWith(
		"openai-completions",
		(response) => {
			response.writeHead(401, { "content-type": "text/plain" });
			response.end("Incorrect API key provided");
		},
		{ maxRetries: 0 },
	);
	const exits: number[] = [];
	const exit = (code: number) => {
		exits.push(code);
	};
	stopIfAttemptRefused("error", providerMessage, exit);
	stopIfAttemptRefused("aborted", refusedMessage, exit);
	assert.deepEqual(exits, []);
	stopIfAttemptRefused("error", refusedMessage, exit);
	assert.deepEqual(exits, [1]);
});

for (const status of [409, 529]) {
	void test(`native HTTP ${status} retains its trusted status and stops only a fenced attempt`, async () => {
		let calls = 0;
		const message = await completeWith(
			"anthropic-messages",
			(response) => {
				calls += 1;
				response.writeHead(status, { "content-type": "text/plain" });
				response.end(status === 409 ? ATTEMPT_ENDED : SECRET);
			},
			{ maxRetries: 0 },
		);
		assertFailure(message, { kind: "HTTP_ERROR", phase: "request", status }, "anthropic-messages");
		const failure = modelFailure(message);
		assert.deepEqual(
			{ ...failure, at: null },
			{
				kind: "HTTP_ERROR",
				source: "ADAPTER",
				phase: "request",
				status,
				at: null,
			},
		);
		assert.ok(typeof failure.at === "number");
		assert.equal(refusesAttempt(message), status === 409);
		const exits: number[] = [];
		stopIfAttemptRefused("error", message, (code) => {
			exits.push(code);
		});
		assert.deepEqual(exits, status === 409 ? [1] : []);
		assert.equal(calls, 1);
		assert.ok(!JSON.stringify(message.diagnostics).includes(SECRET));
	});
}

void test("native stream errors retain their response-stage diagnostic", async () => {
	const message = await completeWith(
		"anthropic-messages",
		(response) => {
			response.writeHead(200, { "content-type": "text/event-stream" });
			response.end(
				`event: error\ndata: ${JSON.stringify({
					type: "error",
					error: {
						type: "overloaded_error",
						message: SECRET,
					},
				})}\n\n`,
			);
		},
		{ maxRetries: 0 },
	);
	assertFailure(
		message,
		{ kind: "STREAM_ERROR_EVENT", phase: "response_body" },
		"anthropic-messages",
	);
	assert.equal(refusesAttempt(message), false);
});

/** A model with strict tools and a tool that prefers them, so a strict-limit 400 makes the adapter resend without. */
const STRICT_FALLBACK = {
	modelId: "claude-fable-5",
	tools: [createReadToolDefinition("/workspace")],
};

for (const resend of ["succeeds", "fails"] as const) {
	void test(`anthropic-messages times a call from its first request when the strict-tools resend ${resend}`, async () => {
		let requests = 0;
		const message = await completeWith(
			"anthropic-messages",
			(response) => {
				requests += 1;
				if (requests === 1) {
					// oxlint-disable-next-line no-restricted-globals -- the provider answers the first request late, which is the behaviour under test
					setTimeout(() => {
						response.writeHead(400, { "content-type": "application/json" });
						response.end(
							JSON.stringify({
								type: "error",
								error: { type: "invalid_request_error", message: "Too many strict tools (21)" },
							}),
						);
					}, 80);
					return;
				}
				if (resend === "fails") {
					response.writeHead(500, {
						"content-type": "application/json",
						"x-should-retry": "false",
					});
					response.end(JSON.stringify({ error: { message: SECRET } }));
					return;
				}
				response.writeHead(200, { "content-type": "text/event-stream" });
				for (const event of [
					{
						type: "message_start",
						message: {
							id: "m",
							type: "message",
							role: "assistant",
							model: "claude-fable-5",
							content: [],
							stop_reason: null,
							usage: { input_tokens: 1, output_tokens: 0 },
						},
					},
					{ type: "content_block_start", index: 0, content_block: { type: "text", text: "" } },
					{ type: "content_block_delta", index: 0, delta: { type: "text_delta", text: "ok" } },
					{ type: "content_block_stop", index: 0 },
					{
						type: "message_delta",
						delta: { stop_reason: "end_turn" },
						usage: { output_tokens: 1 },
					},
					{ type: "message_stop" },
				]) {
					response.write(`event: ${event.type}\ndata: ${JSON.stringify(event)}\n\n`);
				}
				response.end();
			},
			{ maxRetries: 0 },
			STRICT_FALLBACK,
		);
		assert.equal(requests, 2);
		assert.deepEqual(
			message.diagnostics?.map((diagnostic) => diagnostic.type),
			resend === "succeeds"
				? ["anthropic_strict_tools_fallback", "anthropic_messages_call"]
				: [
						"anthropic_strict_tools_fallback",
						"anthropic_messages_failure",
						"anthropic_messages_call",
					],
		);
		if (resend === "fails") {
			assert.equal(message.stopReason, "error");
			assert.deepEqual(
				{ ...modelFailure(message), at: null },
				{ kind: "HTTP_ERROR", source: "ADAPTER", phase: "request", status: 500, at: null },
			);
		} else {
			assert.equal(message.stopReason, "stop");
		}
		const { elapsedMs } = assertCall(message, resend === "succeeds", "anthropic-messages");
		assert.ok(elapsedMs >= 80, "the rejected strict request is part of the call");
		assert.ok(!JSON.stringify(message.diagnostics).includes(SECRET));
	});
}
