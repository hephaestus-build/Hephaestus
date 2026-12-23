import assert from "node:assert/strict";
import { spawn, spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import {
	appendFileSync,
	existsSync,
	mkdirSync,
	readFileSync,
	symlinkSync,
	writeFileSync,
} from "node:fs";
import { syncBuiltinESMExports } from "node:module";
import nodePath from "node:path";
import { mock } from "node:test";
import { setTimeout as sleep } from "node:timers/promises";

import {
	createAssistantMessageEventStream,
	normalizeContext,
	type AssistantMessage,
	type Model,
} from "@earendil-works/pi-ai";
import { openAICompletionsApi } from "@earendil-works/pi-ai/api/openai-completions.lazy";

import {
	type AgentSession,
	createBashToolDefinition,
	createFindToolDefinition,
	createGrepToolDefinition,
	DEFAULT_MAX_BYTES,
	DEFAULT_MAX_LINES,
	type ExtensionFactory,
	formatSize,
	truncateHead,
	truncateLine,
	type ToolDefinition,
} from "@earendil-works/pi-coding-agent";

import { isJsonObject } from "../../../../../../docker/agents/practice-scripts/lib/core/json.ts";
import { z } from "../../../../../../docker/agents/practice-scripts/lib/core/practice-script.ts";
import {
	resolveTaskPaths,
	SUPPORTED_SCHEMA_VERSION,
} from "../../../main/resources/agent/pi-task-paths.ts";
import {
	AUTHENTICATION_PRACTICE,
	GOLDEN_INPUTS,
	GOLDEN_RECORD,
	PRACTICES_DIR,
	stageGoldenWorkspace,
} from "./golden-review-workspace.ts";

const LIB = nodePath.resolve(
	import.meta.dirname,
	"../../../../../../docker/agents/practice-scripts/lib",
);

export const INVALID_META_PROGRAM = `import { definePracticeScript } from "@hephaestus/practice-scripts";
export default definePracticeScript({
    meta: { limits: {} },
    async run() { return { outcome: "MET" }; },
});
`;

function emptyModelStream() {
	const message = {
		role: "assistant",
		content: [],
		api: "openai-completions",
		provider: "test",
		model: "test-model",
		usage: {
			input: 0,
			output: 0,
			cacheRead: 0,
			cacheWrite: 0,
			totalTokens: 0,
			cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0, total: 0 },
		},
		stopReason: "stop",
		timestamp: Date.now(),
	} satisfies AssistantMessage;
	const stream = createAssistantMessageEventStream();
	stream.push({ type: "start", partial: message });
	stream.push({ type: "done", reason: "stop", message });
	return stream;
}

/** A model call through the provider client, as a review session makes it, to the gateway the runner names. */
function gatewayStream(options?: { fetch?: typeof fetch; signal?: AbortSignal }) {
	const model = {
		id: "test-model",
		name: "Test model",
		api: "openai-completions",
		provider: "test",
		baseUrl: `${process.env.LLM_PROXY_URL ?? ""}/v1`,
		reasoning: false,
		input: ["text"],
		cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 },
		contextWindow: 128_000,
		maxTokens: 16_384,
	} satisfies Model<"openai-completions">;
	return openAICompletionsApi().streamSimple(
		model,
		normalizeContext({ messages: [{ role: "user", content: "Review.", timestamp: 0 }] }),
		{ apiKey: "job-token", maxRetries: 0, ...options },
	);
}

export function codingAgentExports(
	cwd: string,
	manager: unknown,
	onResourceLoad?: (options: {
		systemPrompt: string;
		agentsFilesOverride?: () => unknown;
		extensionFactories?: ExtensionFactory[];
	}) => void,
	beforeRuntime?: () => void,
) {
	return {
		defineTool: (tool: unknown) => tool,
		createBashToolDefinition,
		createFindToolDefinition,
		createGrepToolDefinition,
		DEFAULT_MAX_BYTES,
		DEFAULT_MAX_LINES,
		formatSize,
		truncateHead,
		truncateLine,
		estimateTokens: (message: { content: string }) => Math.ceil(message.content.length / 4),
		createCodemodeExtension: () => () => undefined,
		getAgentDir: () => cwd,
		DefaultResourceLoader: class {
			constructor(options: {
				systemPrompt: string;
				agentsFilesOverride?: () => unknown;
				extensionFactories?: ExtensionFactory[];
			}) {
				onResourceLoad?.(options);
			}
			readonly loaded = Promise.resolve();
			async reload() {
				await this.loaded;
			}
		},
		SettingsManager: { create: () => ({ getSettings: () => ({}) }), inMemory: () => ({}) },
		SessionManager: { create: () => manager, inMemory: () => manager, open: () => manager },
		ModelRuntime: {
			async create() {
				beforeRuntime?.();
				return {
					registerProvider: () => undefined,
					getModel: () => ({ id: "test-model", contextWindow: 128_000, maxTokens: 16_384 }),
				};
			},
		},
	};
}

export function mockPiCodingAgent(
	cwd: string,
	manager: unknown,
	overrides: Record<string, unknown>,
	onResourceLoad?: Parameters<typeof codingAgentExports>[2],
	beforeRuntime?: Parameters<typeof codingAgentExports>[3],
) {
	mock.module("@earendil-works/pi-coding-agent", {
		exports: {
			...codingAgentExports(cwd, manager, onResourceLoad, beforeRuntime),
			...overrides,
		},
	});
}

export async function mockChange(overrides: Record<string, unknown>) {
	const change = new URL("../../../main/resources/agent/pi-change.ts", import.meta.url).href;
	const derived: unknown = await import(change);
	assert.ok(typeof derived === "object" && derived !== null);
	mock.module(change, { exports: { ...derived, ...overrides } });
}

export type SessionBehaviour =
	| "submit"
	| "read-change"
	| "silent"
	| "hang"
	| "budget"
	| "crash"
	| "unreachable"
	/** The provider client ends each call as aborted, with no word from the model and no error. */
	| "aborted"
	/** One model call through the real provider client to the gateway at `LLM_PROXY_URL`. */
	| "gateway";

/** The last message of each session in which no model answers. */
const UNANSWERED = new Map<unknown, object>([
	["unreachable", { stopReason: "error", errorMessage: "Provider unavailable" }],
	["aborted", { stopReason: "aborted" }],
]);

export interface StagedPractice {
	itemKind?: string | undefined;
	slug: string;
	program?: string;
	inputs?: boolean;
	readsSources?: readonly string[];
	/** Context paths make the runner measure its practices one at a time, on the serial path. */
	contextPaths?: readonly string[];
	/** A practice with questions is reviewed one question per model call. */
	questions?: readonly { key: string; text: string }[];
}

export const SESSION_CANDIDATE = {
	outcome: "NOT_MET",
	summary: "Added authentication call is insecure",
	explanation: "The changed authentication code calls insecure().",
	citations: [],
	problems: [
		{
			severity: "MAJOR",
			summary: "Login calls insecure() on every sign-in",
			explanation: "The added line calls insecure() where the criteria ask for checked().",
			citations: [
				{
					sourceKind: "scm.pull-request.core",
					sourcePath: "evidence/metadata.json",
					path: "evidence/metadata.json",
					startLine: 1,
					endLine: 1,
					quote: JSON.stringify(GOLDEN_RECORD),
				},
			],
			basis: {
				type: "duty",
				criterionQuote: "Added authentication calls use checked(), not insecure().",
				event: 0,
				explanation:
					"The pull request adds a sign-in, which the criteria require to use checked().",
			},
		},
	],
	evidence: {},
};

export function publicProgram(before = ""): string {
	return `import { definePracticeScript } from "@hephaestus/practice-scripts";
export default definePracticeScript({
	meta: {},
	async run(ctx) {
		let note = "none";
		${before}
		await ctx.evidence.record("metadata.json");
		return {
			outcome: "DOES_NOT_APPLY",
			summary: \`No user interface changes; note \${note}\`,
			explanation: "The change adds no view, template or component.",
			citations: [await ctx.evidence.citeRecord("metadata.json", 1)],
			evidence: {
				inapplicability: {
					consulted: ["scm.pull-request.core"],
					prerequisite: "user interface views",
					ruledOutBy: "The record names one changed Java file.",
				},
			},
		};
	},
});
`;
}

export function stagePractices(
	cwd: string,
	practices: readonly StagedPractice[],
	practiceScripts = PRACTICES_DIR,
): void {
	stageGoldenWorkspace(
		cwd,
		SUPPORTED_SCHEMA_VERSION,
		readFileSync(
			new URL("../../../main/resources/agent/pi-orchestrator.md", import.meta.url),
			"utf8",
		),
		practiceScripts,
	);
	const write = (file: string, text: string) => {
		mkdirSync(nodePath.dirname(nodePath.join(cwd, file)), { recursive: true });
		writeFileSync(nodePath.join(cwd, file), text);
	};
	write("package.json", '{"type":"module"}\n');
	symlinkSync(LIB, nodePath.join(cwd, nodePath.dirname(practiceScripts), "lib"));
	symlinkSync(
		nodePath.resolve(LIB, "../kits"),
		nodePath.join(cwd, nodePath.dirname(practiceScripts), "kits"),
	);
	write(
		"catalog/practices/index.json",
		JSON.stringify(
			practices.map(
				({
					slug,
					readsSources = ["scm.pull-request.core", "scm.pull-request.diff"],
					contextPaths,
					questions,
				}) => ({
					slug,
					name: "Authentication review",
					readsSources,
					exhaustiveSources: ["scm.pull-request.diff"],
					versionId: "7",
					...(contextPaths === undefined ? {} : { contextPaths }),
					...(questions === undefined ? {} : { questions }),
				}),
			),
		),
	);
	for (const { slug, program, inputs = true, itemKind = GOLDEN_INPUTS.kind } of practices) {
		write(`catalog/practices/${slug}.md`, AUTHENTICATION_PRACTICE);
		if (inputs) {
			write(
				`${practiceScripts}/${slug}.inputs.json`,
				JSON.stringify({
					...GOLDEN_INPUTS,
					kind: itemKind,
					scope: {
						...GOLDEN_INPUTS.scope,
						item: { ...GOLDEN_INPUTS.scope.item, kind: itemKind },
					},
					practice: { ...GOLDEN_INPUTS.practice, slug },
				}),
			);
		}
		if (program !== undefined) {
			write(`${practiceScripts}/${slug}.ts`, program);
		}
	}
}

export interface RunnerExit {
	status: number | null;
	stderr: string;
}

// Run in a child process so the test process can keep answering proxy requests.
/**
 * The credential that `runRunner` gives the runner. It is unique to each test process: a test that searches every
 * process environment on the host for it must not find a value that another run on the same host holds.
 */
export const RUNNER_CREDENTIAL = `job-token-${randomUUID()}`;

export async function runRunner(
	cwd: string,
	sessions: Record<string, SessionBehaviour>,
	env: Record<string, string> = {},
): Promise<RunnerExit> {
	const firstCompletion = env.PI_HOST_FIRST_COMPLETION;
	// A diagnostic names a practice by its position in the practice index.
	const firstCompletionAt =
		firstCompletion === undefined ? undefined : practiceIndexOf(cwd).indexOf(firstCompletion);
	const child = spawn(
		process.execPath,
		["--experimental-test-module-mocks", import.meta.filename],
		{
			env: {
				...process.env,
				PI_HOST_SCENARIO: JSON.stringify(sessions),
				PI_RUNNER_CWD: cwd,
				PI_CODING_AGENT_DIR: cwd,
				AGENT_BUDGET_MS: "60000",
				PI_PRACTICE_MODEL_CALLS: "36",
				PI_PRACTICE_OUTPUT_TOKENS: "48000",
				PI_PRACTICE_INPUT_TOKENS: "342000",
				PI_SESSION_LIMIT: "64",
				LLM_PROXY_URL: "https://unused.invalid",
				LLM_PROXY_CLAIM: '{"x-agent-run":"run-1","x-agent-epoch":"1"}',
				...env,
			},
			stdio: ["pipe", "ignore", "pipe", ...(firstCompletion === undefined ? [] : ["ipc" as const])],
		},
	);
	// The runner takes its credential on standard input, as the review's run program passes it.
	child.stdin?.end(RUNNER_CREDENTIAL);
	let stderr = "";
	let released = false;
	assert.ok(child.stderr !== null);
	child.stderr.setEncoding("utf8");
	child.stderr.on("data", (chunk: string) => {
		stderr += chunk;
		if (
			firstCompletionAt !== undefined &&
			!released &&
			stderr.includes(`[pi-runner] practice.program_finished practice=${firstCompletionAt} `)
		) {
			released = true;
			child.send("first-program-completed");
		}
	});
	const timer = setTimeout(() => {
		child.kill("SIGKILL");
	}, 60_000);
	await once(child, "close");
	clearTimeout(timer);
	return { status: child.exitCode, stderr };
}

const parseJson = (text: string): unknown => JSON.parse(text);
const hasText = (value: string | undefined): value is string => value !== undefined && value !== "";

export function readJsonFile(cwd: string, file: string): unknown {
	return parseJson(readFileSync(nodePath.join(cwd, file), "utf8"));
}

export function field(value: unknown, key: string): unknown {
	if (typeof value !== "object" || value === null) {
		return undefined;
	}
	const found: unknown = Reflect.get(value, key);
	return found;
}

/** What the runner told the model in its tool replies, accepted or refused: where a refusal says why. */
export function repliedText(replies: readonly unknown[]): string {
	return replies
		.flatMap((entry) => {
			const reply = isJsonObject(entry) ? entry.reply : undefined;
			const content = isJsonObject(reply) && Array.isArray(reply.content) ? reply.content : [];
			return content.flatMap((part: unknown) =>
				isJsonObject(part) && typeof part.text === "string" ? [part.text] : [],
			);
		})
		.join("\n");
}

/**
 * Every tool reply of a run, accepted and refused, as the model read it, with the refusal and tool
 * error reasons that the runner kept in runner-debug.json for the calls the SDK answered itself.
 */
export function toldTheModel(cwd: string): string {
	const debugPath = nodePath.join(cwd, "out/runner-debug.json");
	const debug: unknown = existsSync(debugPath) ? parseJson(readFileSync(debugPath, "utf8")) : {};
	const turns: unknown[] = isJsonObject(debug) && Array.isArray(debug.turns) ? debug.turns : [];
	const reasons = turns.flatMap((turn: unknown) =>
		isJsonObject(turn)
			? [turn.refusalReasons, turn.toolErrorReasons].flatMap((list) =>
					Array.isArray(list) ? list.filter((reason) => typeof reason === "string") : [],
				)
			: [],
	);
	return [
		repliedText([...capturedLines(cwd, "submitted"), ...capturedLines(cwd, "refused")]),
		...reasons,
	].join("\n");
}

/** The slugs of the task's practice index, in its order. */
export function practiceIndexOf(cwd: string): string[] {
	const task: unknown = parseJson(readFileSync(nodePath.join(cwd, "task.json"), "utf8"));
	const index: unknown = parseJson(readFileSync(resolveTaskPaths(cwd, task).practiceIndex, "utf8"));
	return Array.isArray(index)
		? index.flatMap((entry: unknown) =>
				isJsonObject(entry) && typeof entry.slug === "string" ? [entry.slug] : [],
			)
		: [];
}

export function capturedLines(cwd: string, name: string): unknown[] {
	const file = nodePath.join(cwd, "captured", `${name}.jsonl`);
	return existsSync(file)
		? readFileSync(file, "utf8")
				.split("\n")
				.filter((line) => line !== "")
				.map(parseJson)
		: [];
}

/** The completed practices actually sent as individual staging requests, in stable practice order. */
export function stagedRequest(cwd: string): Record<string, unknown> {
	const requests = capturedLines(cwd, "staging").map((entry) => field(entry, "body"));
	const outcomes = (name: string) =>
		requests
			.flatMap((request) => {
				const values = field(request, name);
				assert.ok(Array.isArray(values));
				return values.map((value: unknown) => value);
			})
			.toSorted((a, b) =>
				String(field(a, "practiceSlug")).localeCompare(String(field(b, "practiceSlug"))),
			);
	assert.ok(isJsonObject(requests[0]));
	return { ...requests[0], results: outcomes("results"), nonResults: outcomes("nonResults") };
}

/** A model's whole answer as an OpenAI completions stream, from its message delta. */
function answerStream(delta: object, finishReason: string): string {
	return [
		{ choices: [{ index: 0, delta: { role: "assistant", ...delta }, finish_reason: null }] },
		{
			choices: [{ index: 0, delta: {}, finish_reason: finishReason }],
			usage: { prompt_tokens: 10, completion_tokens: 2, total_tokens: 12 },
		},
	]
		.map(
			(chunk) =>
				`data: ${JSON.stringify({ id: "answer", object: "chat.completion.chunk", ...chunk })}\n\n`,
		)
		.join("")
		.concat("data: [DONE]\n\n");
}

/** The text of a request's messages with one of these roles, in order. */
function textOf(request: unknown, ...roles: string[]): string {
	const messages = field(request, "messages");
	return (Array.isArray(messages) ? messages : [])
		.filter((message) => roles.includes(String(field(message, "role"))))
		.flatMap((message): unknown[] => {
			const content = field(message, "content");
			return Array.isArray(content) ? content.map((part) => field(part, "text")) : [content];
		})
		.filter((text) => typeof text === "string")
		.join("\n");
}

/**
 * The model submits the harness's candidate, then ends its turn once the tool has answered. With PI_HOST_ANSWERS, a
 * list of answer_question arguments, it answers each call of a question session with the next of them instead.
 */
function modelAnswer(request: unknown, answers: unknown[]): string {
	const messages = field(request, "messages");
	const answered =
		Array.isArray(messages) && messages.some((message) => field(message, "role") === "tool");
	if (answered) {
		return answerStream({ content: "Done." }, "stop");
	}
	const next = answers.shift();
	const [name, args] =
		next === undefined ? ["submit_result", SESSION_CANDIDATE] : ["answer_question", next];
	return answerStream(
		{
			tool_calls: [
				{
					index: 0,
					id: "call-1",
					type: "function",
					function: { name, arguments: JSON.stringify(args) },
				},
			],
		},
		"tool_calls",
	);
}

/**
 * pi-session-dispatch.spec.ts runs the runner on the real SDK, so that every way to build a session is the real one. It
 * counts each Pi session where the SDK constructs it, which of them a call to the factory returned, and each model
 * session of the composer's. The counts are written as the process exits.
 */
async function runOnRealSdk(cwd: string): Promise<void> {
	mkdirSync(nodePath.join(cwd, "captured"), { recursive: true });
	const capture = (name: string, value: unknown) => {
		appendFileSync(nodePath.join(cwd, "captured", `${name}.jsonl`), `${JSON.stringify(value)}\n`);
	};
	// The staged workspace has no history to derive a change from.
	await mockChange({ writeChangeView: () => undefined });
	const proxy = process.env.LLM_PROXY_URL;
	assert.ok(proxy !== undefined && proxy !== "");
	// The proxy accepts each practice and its staged outcome. The model submits a result, so the review runs to its
	// admission, or with PI_HOST_MODEL=refuses it refuses each call, so the review ends as the model unreachable.
	let stagedResults = 0;
	const answers = parseJson(process.env.PI_HOST_ANSWERS ?? "[]");
	assert.ok(Array.isArray(answers));
	mock.method(globalThis, "fetch", async (input: string | URL | Request, init?: RequestInit) => {
		const url = input instanceof Request ? input.url : String(input);
		assert.ok(url.startsWith(proxy), `the runner reached only the proxy, not ${url}`);
		const request: unknown = typeof init?.body === "string" ? parseJson(init.body) : {};
		if (url.endsWith("/start-practice")) {
			return Response.json({ practiceSlug: field(request, "practiceSlug"), current: true });
		}
		if (url.endsWith("/check-result")) {
			// Admission refuses what PI_HOST_CHECK_REFUSALS names, as a correction would answer it; by default nothing.
			const results = field(request, "results");
			const practiceSlug = Array.isArray(results) ? field(results[0], "practiceSlug") : undefined;
			const refusals = parseJson(process.env.PI_HOST_CHECK_REFUSALS ?? "[]");
			assert.ok(Array.isArray(refusals));
			capture("checked", { body: request });
			return Response.json({ practiceSlug, correctable: refusals.length > 0, refusals });
		}
		if (url.endsWith("/stage-result")) {
			const outcomes: unknown[] = [field(request, "results"), field(request, "nonResults")].flatMap(
				(list): unknown[] => (Array.isArray(list) ? (list satisfies unknown[]) : []),
			);
			const outcome: unknown = outcomes[0];
			// Whether the practice staged a result, which survived the runner's validation, or a non-result.
			const results = field(request, "results");
			const staged = Array.isArray(results) && results.length > 0;
			stagedResults += staged ? 1 : 0;
			capture("staged", staged ? "result" : "non-result");
			capture("staging", { body: request });
			return Response.json({
				practiceSlug: field(outcome, "practiceSlug"),
				digest: "a".repeat(64),
			});
		}
		if (url.endsWith("/admit-results")) {
			// How many results the review had staged when it asked for admission.
			capture("admission", stagedResults);
			return Response.json({
				contractVersion: 4,
				admissionDigest: "a".repeat(64),
				admitted: [],
				withheld: [],
			});
		}
		capture("model-asked", true);
		const tools = field(request, "tools");
		// What the provider would see: the tools on offer, the tool it must call, and the turn it answers.
		capture("model-requests", {
			tools: (Array.isArray(tools) ? tools : []).map((tool) =>
				field(field(tool, "function"), "name"),
			),
			toolChoice: field(request, "tool_choice") ?? null,
			question: /## Question (?<at>\d+) of/u.exec(textOf(request, "user"))?.groups?.at ?? null,
			correction: textOf(request, "user").includes("### Correction"),
			system: textOf(request, "system", "developer"),
			turn: textOf(request, "user"),
		});
		if (process.env.PI_HOST_MODEL === "refuses") {
			return Response.json({ error: { message: "refused" } }, { status: 400 });
		}
		const answer = modelAnswer(request, answers);
		armFailingRead();
		return new Response(answer, { headers: { "content-type": "text/event-stream" } });
	});

	const sdk = await import("@earendil-works/pi-coding-agent");
	const built: object[] = [];
	const returned = new WeakSet<object>();
	const sessionPrototype: object = sdk.AgentSession.prototype;
	const installToolHooks: unknown = Reflect.get(sessionPrototype, "_installAgentToolHooks");
	assert.ok(
		typeof installToolHooks === "function",
		"a Pi session installs its tool hooks as it is built",
	);
	Reflect.set(
		sessionPrototype,
		"_installAgentToolHooks",
		function recordBuild(this: object, ...args: unknown[]) {
			built.push(this);
			return Reflect.apply(installToolHooks, this, args) as unknown;
		},
	);
	process.on("exit", () => {
		const factorySessions = built.filter((session) => returned.has(session)).length;
		capture("session-use", { factory: factorySessions, direct: built.length - factorySessions });
	});

	const factory = await import("../../../main/resources/agent/pi-session.ts");
	mock.module(new URL("../../../main/resources/agent/pi-session.ts", import.meta.url).href, {
		exports: {
			...factory,
			openRunSession: async (...args: Parameters<typeof factory.openRunSession>) => {
				const opened = await factory.openRunSession(...args);
				returned.add(opened.session);
				await buildBeside(process.env.PI_HOST_BUILD_BESIDE, opened.session, args[0]);
				return opened;
			},
		},
	});
	const composerModel = await import("../../../main/resources/agent/review-composer-model.ts");
	mock.module(
		new URL("../../../main/resources/agent/review-composer-model.ts", import.meta.url).href,
		{
			exports: {
				...composerModel,
				ModelSession: new Proxy(composerModel.ModelSession, {
					construct: (target, args, newTarget) => {
						capture("model-sessions", true);
						const made: unknown = Reflect.construct(target, args, newTarget);
						assert.ok(typeof made === "object" && made !== null);
						return made;
					},
				}),
			},
		},
	);

	const { deriveChangeView } = await import("../../../main/resources/agent/pi-change-view.ts");
	deriveChangeView(cwd);
	const { runReviewJob } = await import("../../../main/resources/agent/pi-runner.ts");
	await runReviewJob();
}

/** Whether a value is the constructor of a Pi session's agent. */
function isAgentType(
	value: unknown,
): value is new (options: {
	streamFn: AgentSession["agent"]["streamFunction"];
}) => AgentSession["agent"] {
	return typeof value === "function";
}

/** An earlier answer in the stored session that the restore fixture continues. */
const STORED_ANSWER: AssistantMessage = {
	role: "assistant",
	content: [{ type: "text", text: "Earlier answer." }],
	api: "openai-completions",
	provider: "proxy",
	model: "test-model",
	usage: {
		input: 1,
		output: 1,
		cacheRead: 0,
		cacheWrite: 0,
		totalTokens: 2,
		cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0, total: 0 },
	},
	stopReason: "stop",
	timestamp: Date.now(),
};

/**
 * A runner that also builds a second Pi session past the factory, beside its factory session, and goes on with the
 * factory's session if that build fails.
 */
async function buildBeside(
	how: string | undefined,
	opened: AgentSession,
	place: { cwd: string; agentDir: string },
): Promise<void> {
	if (how === undefined) {
		return;
	}
	const sdk = await import("@earendil-works/pi-coding-agent");
	const agentDir = nodePath.join(place.cwd, ".pi-beside");
	const sessionDir = nodePath.join(agentDir, "sessions");
	let restored: unknown;
	if (how === "restore") {
		// A stored session to continue: Pi writes a session once it holds an answer.
		const stored = sdk.SessionManager.create(place.cwd, sessionDir);
		stored.appendMessage({ role: "user", content: "Earlier.", timestamp: Date.now() });
		stored.appendMessage(STORED_ANSWER);
		restored = sdk.SessionManager.continueRecent(place.cwd, sessionDir);
		assert.ok(restored instanceof sdk.SessionManager);
		assert.equal(
			restored.getSessionId(),
			stored.getSessionId(),
			"the SDK continues the stored session",
		);
	}
	try {
		if (how === "construct") {
			// Its own agent, of the factory session's agent type, so the factory's session keeps its agent.
			const agentType: unknown = opened.agent.constructor;
			assert.ok(isAgentType(agentType));
			new sdk.AgentSession({
				agent: new agentType({ streamFn: opened.agent.streamFunction }),
				sessionManager: sdk.SessionManager.inMemory(place.cwd),
				settingsManager: opened.settingsManager,
				resourceLoader: opened.resourceLoader,
				modelRuntime: opened.modelRuntime,
				cwd: place.cwd,
			}).dispose();
			return;
		}
		// "restore" continues the stored session, as a runner that resumes one would.
		const sessionManager =
			restored instanceof sdk.SessionManager ? restored : sdk.SessionManager.inMemory(place.cwd);
		const { session } = await sdk.createAgentSessionFromServices({
			services: await sdk.createAgentSessionServices({ cwd: place.cwd, agentDir }),
			sessionManager,
		});
		session.dispose();
	} catch {
		// The review goes on with the factory's session.
	}
}

/**
 * PI_HOST_FAILING_READ: `{ path, skip }`. Once the harness arms it, as the model answers, each read of a file whose path
 * ends with `path` fails as a disk that stops answering does, after the first `skip` of them.
 */
const failingRead = z
	.object({ path: z.string().min(1), skip: z.number().int().nonnegative() })
	.optional()
	.parse(
		hasText(process.env.PI_HOST_FAILING_READ)
			? parseJson(process.env.PI_HOST_FAILING_READ)
			: undefined,
	);
let armedReads: number | null = null;
function armFailingRead(): void {
	armedReads ??= failingRead === undefined ? null : 0;
}
if (failingRead !== undefined) {
	const { default: fs } = await import("node:fs");
	const read = fs.readFileSync;
	mock.method(fs, "readFileSync", (file: unknown, ...rest: unknown[]): unknown => {
		if (
			armedReads !== null &&
			typeof file === "string" &&
			file.endsWith(`/${failingRead.path}`) &&
			(armedReads += 1) > failingRead.skip
		) {
			throw Object.assign(new Error(`EIO: i/o error, read '${file}'`), { code: "EIO" });
		}
		return Reflect.apply(read, fs, [file, ...rest]);
	});
	// The runner imports readFileSync by name, so the replacement must reach its binding too.
	syncBuiltinESMExports();
}

const realSdkCwd = process.env.PI_HOST_REAL_SDK;
if (realSdkCwd !== undefined && realSdkCwd !== "") {
	await runOnRealSdk(realSdkCwd);
}

const scenario = process.env.PI_HOST_SCENARIO;
if (scenario !== undefined && scenario !== "" && (realSdkCwd === undefined || realSdkCwd === "")) {
	const firstCompletion = process.env.PI_HOST_FIRST_COMPLETION;
	if (firstCompletion !== undefined) {
		const released = Promise.withResolvers<undefined>();
		process.once("message", (message) => {
			assert.equal(message, "first-program-completed");
			process.disconnect();
			released.resolve(undefined);
		});
		const host =
			await import("../../../../../../docker/agents/practice-scripts/lib/core/program-host.ts");
		mock.module(nodePath.join(LIB, "core/program-host.ts"), {
			exports: {
				...host,
				runPracticeProgram: async (...args: Parameters<typeof host.runPracticeProgram>) => {
					const outcome = await host.runPracticeProgram(...args);
					// Keep both programs real; release the later outcome only after the first completed.
					if (args[1].slug !== firstCompletion) {
						await released.promise;
					}
					return outcome;
				},
			},
		});
	}
	const cwd = process.env.PI_RUNNER_CWD;
	assert.ok(cwd !== undefined && cwd !== "");
	const sessions: unknown = JSON.parse(scenario);
	assert.ok(typeof sessions === "object" && sessions !== null);
	const behaviourOf = (slug: string): unknown => field(sessions, slug) ?? "submit";
	const contextRoot = field(
		parseJson(readFileSync(nodePath.join(cwd, "task.json"), "utf8")),
		"contextRoot",
	);
	assert.ok(typeof contextRoot === "string");
	const metadataPath = `${contextRoot}/metadata.json`;
	// A file or a repository has a tree record instead of a work record.
	const recordPath =
		hasText(process.env.PI_HOST_SCAN_PATH) ||
		(!existsSync(nodePath.join(cwd, metadataPath)) &&
			existsSync(nodePath.join(cwd, contextRoot, "item.json")))
			? `${contextRoot}/item.json`
			: metadataPath;
	// PI_HOST_READ_PATH names the one file a session reads instead of the record.
	const sessionReadPath = process.env.PI_HOST_READ_PATH ?? recordPath;
	mkdirSync(nodePath.join(cwd, "captured"), { recursive: true });
	const capture = (name: string, value: unknown) => {
		appendFileSync(nodePath.join(cwd, "captured", `${name}.jsonl`), `${JSON.stringify(value)}\n`);
	};
	// PI_HOST_HOLD_UNTIL_STARTED={"slow":"quick-three"} or {"a":["b","c"]}: a practice's model call lasts until every
	// named practice's call has started, or 5 s at most. A test can then order sessions without racing a wall clock.
	// The bound stays below the runner's 10 s start credit, so that credit cannot start a named practice in time.
	const holds = parseJson(process.env.PI_HOST_HOLD_UNTIL_STARTED ?? "{}");
	const starts = new Map<string, PromiseWithResolvers<undefined>>();
	const startOf = (slug: string) => {
		const start = starts.get(slug) ?? Promise.withResolvers<undefined>();
		starts.set(slug, start);
		return start;
	};
	const holdUntilStarted = async (slug: string) => {
		const until = field(holds, slug);
		if (until !== undefined) {
			const slugs = typeof until === "string" ? [until] : until;
			assert.ok(Array.isArray(slugs) && slugs.every((name: unknown) => typeof name === "string"));
			await Promise.race([
				Promise.all(slugs.map(async (name) => startOf(name).promise)),
				sleep(5000),
			]);
		}
	};

	await mockChange({
		writeChangeView: () => {
			capture("change-view", true);
		},
	});
	const realFetch = globalThis.fetch;
	// A practice's start that the gateway refuses, as while the server restarts: for that many milliseconds from its
	// first call, or for good when null.
	const startRefusals = parseJson(process.env.PI_HOST_START_REFUSED ?? "{}");
	const refusedSince = new Map<string, number>();
	const grantedCorrections = new Map<string, string>();
	let lostChecks = 0;
	const checkResult = (init?: RequestInit): Response => {
		// PI_HOST_CHECK_REFUSALS: what admission would refuse of a checked result. As on the server, the first check
		// that finds a refusal grants the practice's one correction, and a check of the same result again answers as
		// the grant did. PI_HOST_CHECK_FAILURES: how many checks the server answers but the runner never receives.
		assert.ok(typeof init?.body === "string");
		const request = parseJson(init.body);
		capture("checked", { body: request });
		assert.ok(isJsonObject(request));
		const { results } = request;
		assert.ok(Array.isArray(results) && results.length === 1);
		const practiceSlug = String(field(results[0], "practiceSlug"));
		const checked = JSON.stringify(field(results[0], "candidate"));
		const refusals = parseJson(process.env.PI_HOST_CHECK_REFUSALS ?? "[]");
		const refused = Array.isArray(refusals) && refusals.length > 0;
		if (refused && !grantedCorrections.has(practiceSlug)) {
			grantedCorrections.set(practiceSlug, checked);
		}
		if (lostChecks < Number(process.env.PI_HOST_CHECK_FAILURES ?? "0")) {
			lostChecks += 1;
			throw new TypeError("fetch failed", { cause: { code: "ECONNRESET" } });
		}
		return Response.json({
			practiceSlug,
			correctable: refused && grantedCorrections.get(practiceSlug) === checked,
			refusals,
		});
	};
	mock.method(globalThis, "fetch", async (input: string | URL | Request, init?: RequestInit) => {
		const url = input instanceof Request ? input.url : String(input);
		if (url.endsWith("/start-practice")) {
			assert.ok(typeof init?.body === "string");
			const request = parseJson(init.body);
			assert.ok(isJsonObject(request));
			const slug = String(request.practiceSlug);
			const refusedFor = field(startRefusals, slug);
			if (refusedFor !== undefined) {
				const since = refusedSince.get(slug) ?? performance.now();
				refusedSince.set(slug, since);
				if (refusedFor === null || performance.now() - since < Number(refusedFor)) {
					capture("start-refused", { slug });
					throw new TypeError("fetch failed", { cause: { code: "ECONNREFUSED" } });
				}
			}
			return Response.json({ practiceSlug: request.practiceSlug, current: true });
		}
		if (url.endsWith("/check-result")) {
			return checkResult(init);
		}
		if (url.endsWith("/stage-result")) {
			assert.ok(typeof init?.body === "string");
			const request = parseJson(init.body);
			capture("staging", { body: request });
			assert.ok(isJsonObject(request));
			const { results, nonResults } = request;
			assert.ok(Array.isArray(results) && Array.isArray(nonResults));
			assert.equal(results.length + nonResults.length, 1);
			return Response.json({
				practiceSlug: field(results[0] ?? nonResults[0], "practiceSlug"),
				digest: "a".repeat(64),
			});
		}
		if (!url.endsWith("/admit-results")) {
			return realFetch(input, init);
		}
		assert.ok(typeof init?.body === "string");
		capture("admission", { body: parseJson(init.body) });
		return Response.json({
			contractVersion: 4,
			admissionDigest: "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
			admitted: [],
			withheld: [],
		});
	});

	const manager = {
		appendCustomEntry: () => undefined,
		getSessionFile: () => undefined,
		getSessionId: () => "host-session",
		buildSessionProjection: () => ({ messages: [] }),
	};
	interface CustomTool {
		name: string;
		parameters: ToolDefinition["parameters"];
		prepareArguments?: (args: unknown) => unknown;
		execute: (id: string, input: unknown) => Promise<unknown>;
	}
	let sessionCount = 0;
	mockPiCodingAgent(cwd, manager, {
		async createAgentSession(options: { customTools: CustomTool[] }) {
			sessionCount += 1;
			const session = sessionCount;
			const handlers = new Set<(event: unknown) => void>();
			const emit = (event: unknown) => {
				for (const handler of handlers) {
					handler(event);
				}
			};
			const submit = options.customTools.find((tool) => tool.name === "submit_result");
			assert.ok(submit, "submit_result is registered");
			async function inspectShell() {
				const shellCommand = process.env.PI_HOST_BASH_COMMAND;
				if (hasText(shellCommand)) {
					const bashTool = options.customTools.find((tool) => tool.name === "bash");
					assert.ok(bashTool);
					emit({
						type: "tool_execution_start",
						toolCallId: "shell",
						toolName: "bash",
						args: { command: shellCommand },
					});
					emit({
						type: "tool_execution_end",
						toolCallId: "shell",
						toolName: "bash",
						isError: false,
						result: await bashTool.execute("shell", { command: shellCommand }),
					});
				}
			}

			const submitCandidate = async (sent: unknown, slug: string, allowFailure: boolean) => {
				try {
					let argumentsToSubmit = submit.prepareArguments?.(sent) ?? sent;
					if (hasText(process.env.PI_HOST_SCAN_PATH)) {
						const payload: string = JSON.stringify({
							tool: { name: submit.name, parameters: submit.parameters },
							args: argumentsToSubmit,
						});
						const validated = spawnSync(
							process.execPath,
							[
								"--experimental-import-meta-resolve",
								"--input-type=module",
								"-e",
								`const { validateToolArguments } = await import(import.meta.resolve("@earendil-works/pi-ai", import.meta.resolve("@earendil-works/pi-coding-agent")));
const { tool, args } = JSON.parse(process.argv[1]);
process.stdout.write(JSON.stringify(validateToolArguments(tool, { name: tool.name, arguments: args })));`,
								payload,
							],
							{ encoding: "utf8" },
						);
						assert.equal(validated.status, 0, validated.stderr);
						argumentsToSubmit = parseJson(validated.stdout);
					}
					armFailingRead();
					const reply = await submit.execute(`submit-${session}`, argumentsToSubmit);
					capture("submitted", { slug, reply });
				} catch (error) {
					// A refusal throws; the SDK hands its message to the model as the tool's result.
					capture(allowFailure ? "submitted" : "refused", {
						slug,
						reply: {
							isError: true,
							content: [
								{ type: "text", text: error instanceof Error ? error.message : String(error) },
							],
						},
					});
					if (!allowFailure) {
						throw error;
					}
				}
			};

			async function submitSessionResult(slug: string): Promise<void> {
				const candidate: unknown = hasText(process.env.PI_HOST_SESSION_CANDIDATE)
					? parseJson(process.env.PI_HOST_SESSION_CANDIDATE)
					: SESSION_CANDIDATE;
				// One correction, or a list of them that the session submits in turn.
				const correction = process.env.PI_HOST_SESSION_CORRECTION;
				const candidates: unknown[] = [
					candidate,
					...(hasText(correction) ? [parseJson(correction)].flat() : []),
				];
				if (process.env.PI_HOST_PROBLEM_DRAFTS === "true") {
					assert.ok(typeof candidate === "object" && candidate !== null);
					const problems = field(candidate, "problems");
					assert.ok(Array.isArray(problems));
					const upsert = options.customTools.find((tool) => tool.name === "upsert_problem");
					assert.ok(upsert);
					for (const problem of problems) {
						try {
							const reply = await upsert.execute(
								"draft",
								upsert.prepareArguments?.(problem) ?? problem,
							);
							capture("problem-drafts", { slug, reply });
						} catch (error) {
							// As for a submission, the SDK hands a refused draft's message to the model.
							capture("refused", {
								slug,
								reply: {
									isError: true,
									content: [
										{ type: "text", text: error instanceof Error ? error.message : String(error) },
									],
								},
							});
							throw error;
						}
					}
					const keyed = Object.fromEntries(
						Object.entries(candidate).filter(([key]) => key !== "problems"),
					);
					await submitCandidate(
						{
							...keyed,
							problemKeys: problems.map((problem: unknown) => field(problem, "key")),
						},
						slug,
						false,
					);
					capture("model-finish", { slug, at: Date.now() });
					capture("model-events", { slug, event: "finish" });
					return;
				}
				for (const sent of candidates) {
					await submitCandidate(sent, slug, hasText(correction));
					capture("model-finish", { slug, at: Date.now() });
					capture("model-events", { slug, event: "finish" });
				}
			}

			async function firstProviderEvent(slug: string): Promise<void> {
				capture("model-events", { slug, event: "headers" });
				// Responses starts the SDK message when headers arrive, before it consumes SSE data.
				emit({ type: "message_start", message: { role: "assistant" } });
				const streamDelays = parseJson(process.env.PI_HOST_STREAM_DELAYS ?? "{}");
				const streamDelay = field(streamDelays, slug);
				if (typeof streamDelay === "number") {
					await sleep(streamDelay);
				}
				if (process.env.PI_HOST_COLD_LEADER !== slug) {
					capture("model-stream", { slug, at: Date.now() });
					capture("model-events", { slug, event: "stream" });
					const message = { role: "assistant", content: [{ type: "text", text: "Reading." }] };
					emit({
						type: "message_update",
						message,
						assistantMessageEvent: {
							type: "text_delta",
							contentIndex: 0,
							delta: "Reading.",
							partial: message,
						},
					});
				}
			}

			let sessionSlug: string | undefined;
			let aborted = false;
			const isAborted = () => aborted;
			let requestedOutput = 100;
			const agent = {
				state: { tools: [] },
				finishTurn: async () => ({ action: "continue" }),
				streamFunction: async (
					_model: unknown,
					_context: unknown,
					requestOptions?: { maxTokens?: number; fetch?: typeof fetch; signal?: AbortSignal },
				) => {
					capture("requests", { slug: sessionSlug, maxTokens: requestOptions?.maxTokens });
					requestedOutput = requestOptions?.maxTokens ?? 100;
					if (sessionSlug !== undefined && behaviourOf(sessionSlug) === "gateway") {
						return gatewayStream(requestOptions);
					}
					return emptyModelStream();
				},
			};
			return {
				extensionsResult: { errors: [] },
				session: {
					state: { messages: [] },
					agent,
					systemPrompt: "",
					model: { contextWindow: 128_000, maxTokens: 16_384 },
					settingsManager: { getCompactionSettings: () => ({ reserveTokens: 16_384 }) },
					sessionManager: manager,
					subscribe(handler: (event: unknown) => void) {
						handlers.add(handler);
						return () => {
							handlers.delete(handler);
						};
					},
					clearQueue: () => undefined,
					pendingMessageCount: 0,
					getContextUsage: () => ({ tokens: 1000, contextWindow: 128_000, percent: 0 }),
					compact: async () => ({}),
					// A session that stays busy, as a native run that never reports its end.
					get isIdle() {
						return sessionSlug === undefined || sessionSlug !== process.env.PI_HOST_BUSY;
					},
					isStreaming: false,
					waitForIdle: async () => {
						if (sessionSlug !== undefined && sessionSlug === process.env.PI_HOST_BUSY) {
							await Promise.withResolvers<never>().promise;
						}
					},
					abortCompaction: () => undefined,
					abort: async () => {
						aborted = true;
						if (sessionSlug === process.env.PI_HOST_STOP_FAILURE) {
							throw new Error("session stop failed");
						}
						// A session whose stop never settles, as a native call that ignores its abort.
						if (sessionSlug === process.env.PI_HOST_UNSETTLED_STOP) {
							await Promise.withResolvers<never>().promise;
						}
					},
					dispose: () => undefined,
					steer: async () => undefined,
					async prompt(
						text: string,
						promptOptions?: { preflightResult?: (disposition: string) => void },
					) {
						promptOptions?.preflightResult?.("started");
						sessionSlug ??= /Submit one result for (?<slug>[a-z0-9-]+) with submit_result/u.exec(
							text,
						)?.groups?.slug;
						const slug = sessionSlug;
						assert.ok(slug !== undefined, "the session's first turn names its practice");
						const behaviour = behaviourOf(slug);
						const delays = parseJson(process.env.PI_HOST_DELAYS ?? "{}");
						const delay = field(delays, slug);
						capture("model-start", { slug, at: Date.now() });
						startOf(slug).resolve(undefined);
						capture("model-events", { slug, event: "start" });
						emit({ type: "turn_start" });
						await firstProviderEvent(slug);
						await holdUntilStarted(slug);
						if (typeof delay === "number") {
							await sleep(delay);
						}
						if (behaviour === "budget") {
							while (!isAborted()) {
								const response = await agent.streamFunction(
									{ maxTokens: 16_384 },
									{ messages: [] },
									{},
								);
								await response.result();
								const output = Math.min(100, requestedOutput);
								emit({
									type: "message_end",
									message: {
										role: "assistant",
										stopReason: "toolUse",
										content: [],
										usage: { input: 100, output, cacheRead: 0, cacheWrite: 0, cost: { total: 0 } },
									},
								});
								emit({ type: "turn_end" });
								await sleep(10);
							}
							return;
						}
						capture("prompts", {
							session,
							slug,
							reviewInput: existsSync(nodePath.join(cwd, `work/review-input/${slug}.json`)),
							changeSupplied: text.includes("### `work/change/diff.patch`"),
						});
						if (behaviour === "hang") {
							await Promise.withResolvers<never>().promise;
						}
						if (behaviour === "gateway") {
							const response = await agent.streamFunction(
								{ maxTokens: 16_384 },
								{ messages: [] },
								{},
							);
							await response.result();
							return;
						}
						const unanswered = UNANSWERED.get(behaviour);
						if (unanswered !== undefined) {
							emit({
								type: "message_end",
								message: { role: "assistant", content: [], ...unanswered },
							});
							return;
						}
						// One answered call, then the process fails outside every runner catch.
						if (behaviour === "crash") {
							emit({
								type: "message_end",
								message: {
									role: "assistant",
									stopReason: "stop",
									content: [{ type: "text", text: "Reading." }],
									usage: {
										input: 100,
										output: 10,
										cacheRead: 0,
										cacheWrite: 0,
										cost: { total: 0 },
									},
								},
							});
							setImmediate(() => {
								throw new Error("the host crashed during a review session");
							});
							await Promise.withResolvers<never>().promise;
						}
						await inspectShell();
						const readPath =
							behaviour === "read-change" ? "work/change/diff.patch" : sessionReadPath;
						capture("reads", { slug, path: readPath });
						emit({
							type: "tool_execution_start",
							toolCallId: `read-${session}`,
							toolName: "read",
							args: { path: readPath },
						});
						emit({
							type: "tool_execution_end",
							toolCallId: `read-${session}`,
							toolName: "read",
							result: {
								content: [
									{ type: "text", text: readFileSync(nodePath.join(cwd, readPath), "utf8") },
								],
								details: {},
							},
							isError: false,
						});
						if (hasText(process.env.PI_HOST_SCAN_PATH)) {
							const read = options.customTools.find((tool) => tool.name === "read");
							assert.ok(read, "the governed scan reader is registered");
							capture(
								"scan-read",
								await read.execute("scan-read", { path: process.env.PI_HOST_SCAN_PATH }),
							);
						}
						const response = await agent.streamFunction(
							{ maxTokens: 16_384 },
							{ messages: [] },
							{},
						);
						await response.result();
						const submits = behaviour === "submit" || behaviour === "read-change";
						emit({
							type: "message_end",
							message: {
								role: "assistant",
								stopReason: submits ? "toolUse" : "stop",
								usage: {
									input: 1000,
									output: 100,
									cacheRead: 0,
									cacheWrite: 0,
									cost: { total: 0 },
								},
								content: submits
									? [
											{
												type: "toolCall",
												id: `submit-${session}`,
												name: "submit_result",
												arguments: {},
											},
										]
									: [{ type: "text", text: "Done." }],
							},
						});
						emit({ type: "turn_end" });
						if (submits) {
							await submitSessionResult(slug);
						}
					},
				},
			};
		},
	});
	const { deriveChangeView } = await import("../../../main/resources/agent/pi-change-view.ts");
	deriveChangeView(cwd);
	const { runReviewJob } = await import("../../../main/resources/agent/pi-runner.ts");
	await runReviewJob();
}
