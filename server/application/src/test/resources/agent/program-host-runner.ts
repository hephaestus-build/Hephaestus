import assert from "node:assert/strict";
import { spawn } from "node:child_process";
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
	validateToolArguments,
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
import { startTestClock } from "./test-clock.ts";

const LIB = nodePath.resolve(
	import.meta.dirname,
	"../../../../../../docker/agents/practice-scripts/lib",
);

/** A package whose module is no workflow. */
export const INVALID_PROGRAM = "export default { workflow: null };\n";

/** The one package of a staged practice, by its slug. */
export const PACKAGE_DIGEST = "d".repeat(64);
const PACKAGE_STEPS = { "read-record": "READ", "check-practice": "AGENT", decide: "CODE" };

/** A package that reads, and then does `each` for its practice with what the read returned. */
function readingProgram(read: string, each: string, imports = ""): string {
	return `import { defineWorkflow } from "@hephaestus/practice-scripts";
${imports}
export default defineWorkflow(async (ctx) => {
	const value = await ctx.read("read-record", async (from) => {${read}
	});
	await ctx.each(ctx.assignments, async (assignment) => {
		${each}
	});
});
`;
}

/** A package that decides its practice itself: `read` returns the decision. */
export const decidingProgram = (read: string, imports?: string): string =>
	readingProgram(read, 'await ctx.decide("decide", assignment, value);', imports);

/** A package that prepares the review of its practice: `read` returns the options of the review. */
export const preparingProgram = (read: string, imports?: string): string =>
	readingProgram(read, 'await ctx.review("check-practice", assignment, value);', imports);

/** Stages a package for one practice, as `WorkflowInputs` of the server does. */
export function stagePackage(cwd: string, place: number, slug: string, program: string): void {
	const folder = nodePath.join(cwd, "inputs/workflows", String(place));
	mkdirSync(folder, { recursive: true });
	const files = {
		"run.json": JSON.stringify({
			packageKey: "test-package",
			packageDigest: PACKAGE_DIGEST,
			identity: `identity-${place}`,
			steps: Object.keys(PACKAGE_STEPS),
			assignments: [{ key: `key-of-${slug}`, practice: slug, slug }],
		}),
		"workflow.json": JSON.stringify({
			steps: Object.entries(PACKAGE_STEPS).map(([name, kind]) => ({ name, kind })),
			practices: { [slug]: { modelPurposes: ["review-agent"] } },
		}),
		"workflow.ts": program,
	};
	for (const [file, text] of Object.entries(files)) {
		writeFileSync(nodePath.join(folder, file), text);
	}
}

/** Where the steps go in a run whose test keeps none of them. */
export const UNKEPT_STEPS_URL = "https://steps.invalid/steps";

/** The answer to a request about a step that the test does not keep, or undefined for each other request. */
export function unkeptStep(url: string): Response | undefined {
	if (!url.startsWith(`${UNKEPT_STEPS_URL}/`)) {
		return undefined;
	}
	return url.endsWith("/begin")
		? Response.json({ stepId: randomUUID(), done: false, tryNumber: 1 })
		: new Response(null, { status: 204 });
}

/** An answer without content. The runner reads each stream, so a stub that returns none ends the run with a rejection. */
export function emptyModelStream() {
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
	/** One model call through the real provider client to the gateway at `LLM_PROXY_URL`, with short reconnect pauses. */
	| "gateway";

const scriptedToolSchema = z.strictObject({ tool: z.string(), args: z.unknown() });

/**
 * What one practice's session does, and what admission answers it, in place of the run-wide PI_HOST_* value. Practices
 * with their own script can then share one runner, because the runner judges each of them alone.
 */
export const sessionScriptSchema = z.strictObject({
	/** What the session submits, in turn. With one entry, a refusal ends the session, as PI_HOST_SESSION_CANDIDATE's. */
	submits: z.array(z.unknown()).min(1).optional(),
	/** Whether the session drafts each problem on its own, then submits the result by their keys. */
	drafts: z.boolean().optional(),
	/** As PI_HOST_BASH_COMMAND. */
	bash: z.string().optional(),
	/** The one file that the session reads instead of the record. */
	reads: z.string().optional(),
	/** A file that a scan's session also reads with its governed reader. Pi then checks what the session submits. */
	scanReads: z.string().optional(),
	/** On the real SDK: the answer_question arguments of its model calls, one per call, in place of a result. */
	answers: z.array(z.unknown()).optional(),
	/** On the real SDK: the tool that each model call calls, in turn, over all sessions of the practice. */
	calls: z.array(scriptedToolSchema).optional(),
	/**
	 * On the real SDK: how the model proxy refuses each call of the practice, with the rule that it names, if any. The
	 * calls before `after` get their answer.
	 */
	refusedCalls: z
		.object({
			status: z.number(),
			rule: z.string().optional(),
			text: z.string(),
			after: z.number().int().optional(),
		})
		.optional(),
	/** What admission would refuse of a checked result. */
	checkRefusals: z.array(z.object({ reason: z.string(), message: z.string() })).optional(),
	/** How many checks the server answers but the runner never receives. */
	checkFailures: z.number().int().nonnegative().optional(),
});
export type SessionScript = z.input<typeof sessionScriptSchema>;
const SESSION_SCRIPTS = "captured/session-scripts.json";

export interface StagedPractice {
	itemKind?: string | undefined;
	slug: string;
	/** The workflow of a package that checks this practice alone. Without one, the built-in review checks it. */
	program?: string;
	inputs?: boolean;
	readsSources?: readonly string[];
	/** Context paths make the runner measure its practices one at a time, on the serial path. */
	contextPaths?: readonly string[];
	/** A practice with questions is reviewed one question per model call. */
	questions?: readonly { key: string; text: string }[];
	session?: SessionScript;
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

/** A package that decides from the record alone, after `before`. */
export const recordProgram = (before = ""): string =>
	decidingProgram(`
		${before}
		await from.evidence.record("metadata.json");
		return {
			outcome: "DOES_NOT_APPLY",
			summary: "No user interface changes",
			explanation: "The change adds no view, template or component.",
			citations: [await from.evidence.citeRecord("metadata.json", 1)],
			evidence: {
				inapplicability: {
					consulted: ["scm.pull-request.core"],
					prerequisite: "user interface views",
					ruledOutBy: "The record names one changed Java file.",
				},
			},
		};`);

/** The toolkit beside the staged inputs, as the agent image links it. */
export function linkToolkit(cwd: string, practiceScripts = PRACTICES_DIR): void {
	writeFileSync(nodePath.join(cwd, "package.json"), '{"type":"module"}\n');
	const beside = nodePath.join(cwd, nodePath.dirname(practiceScripts));
	mkdirSync(beside, { recursive: true });
	symlinkSync(LIB, nodePath.join(beside, "lib"));
	symlinkSync(nodePath.resolve(LIB, "../kits"), nodePath.join(beside, "kits"));
}

/** What each practice's session does, for the run of `runRunner` in this workspace. */
export function scriptSessions(cwd: string, scripts: Record<string, SessionScript>): void {
	const file = nodePath.join(cwd, SESSION_SCRIPTS);
	mkdirSync(nodePath.dirname(file), { recursive: true });
	writeFileSync(file, JSON.stringify(scripts));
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
	linkToolkit(cwd, practiceScripts);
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
					practiceId: "17",
					versionId: "7",
					...(contextPaths === undefined ? {} : { contextPaths }),
					...(questions === undefined ? {} : { questions }),
				}),
			),
		),
	);
	const scripts = practices.flatMap(({ slug, session }) =>
		session === undefined ? [] : [[slug, session] as const],
	);
	if (scripts.length > 0) {
		scriptSessions(cwd, Object.fromEntries(scripts));
	}
	for (const [
		place,
		{ slug, program, inputs = true, itemKind = GOLDEN_INPUTS.kind },
	] of practices.entries()) {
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
			stagePackage(cwd, place, slug, program);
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
	const firstCompletions = env.PI_HOST_FIRST_COMPLETIONS;
	// A diagnostic names a practice by its position in the practice index.
	const index = firstCompletions === undefined ? [] : practiceIndexOf(cwd);
	const firstCompletionLines = (firstCompletions?.split(",") ?? []).map((slug) =>
		existsSync(nodePath.join(cwd, "inputs/workflows", String(index.indexOf(slug))))
			? "[pi-runner] workflow.finished "
			: `[pi-runner] practice.program_finished practice=${index.indexOf(slug)} `,
	);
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
				SANDBOX_STEPS_URL: UNKEPT_STEPS_URL,
				...env,
			},
			stdio: [
				"pipe",
				"ignore",
				"pipe",
				...(firstCompletions === undefined ? [] : ["ipc" as const]),
			],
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
			firstCompletionLines.length > 0 &&
			!released &&
			firstCompletionLines.every((line) => stderr.includes(line))
		) {
			released = true;
			child.send("first-programs-completed");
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
 * error reasons that the runner kept in runner-debug.json for the calls the SDK answered itself. With a practice, only
 * what its own session read.
 */
export function toldTheModel(cwd: string, slug?: string): string {
	const debugPath = nodePath.join(cwd, "out/runner-debug.json");
	const debug: unknown = existsSync(debugPath) ? parseJson(readFileSync(debugPath, "utf8")) : {};
	const turns: unknown[] = isJsonObject(debug) && Array.isArray(debug.turns) ? debug.turns : [];
	const reasons = turns.flatMap((turn: unknown) =>
		isJsonObject(turn) && (slug === undefined || turn.practiceSlug === slug)
			? [turn.refusalReasons, turn.toolErrorReasons].flatMap((list) =>
					Array.isArray(list) ? list.filter((reason) => typeof reason === "string") : [],
				)
			: [],
	);
	return [
		repliedText(
			[...capturedLines(cwd, "submitted"), ...capturedLines(cwd, "refused")].filter(
				(line) => slug === undefined || field(line, "slug") === slug,
			),
		),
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

/** The session scripts that a run's practices were staged with, by slug. */
function sessionScripts(cwd: string) {
	return z
		.record(z.string(), sessionScriptSchema)
		.parse(
			existsSync(nodePath.join(cwd, SESSION_SCRIPTS)) ? readJsonFile(cwd, SESSION_SCRIPTS) : {},
		);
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

/** What the provider would see: the tools on offer, the tool it must call, and the turn it answers. */
function seenByProvider(request: unknown) {
	const tools = field(request, "tools");
	const turn = textOf(request, "user");
	return {
		// The heading of a practice's turn names it.
		slug: /## Turn \d+ of \d+: (?<slug>\S+)/u.exec(turn)?.groups?.slug ?? "",
		tools: (Array.isArray(tools) ? tools : []).map((tool) =>
			field(field(tool, "function"), "name"),
		),
		toolChoice: field(request, "tool_choice") ?? null,
		question: /## Question (?<at>\d+) of/u.exec(turn)?.groups?.at ?? null,
		correction: turn.includes("### Correction"),
		system: textOf(request, "system", "developer"),
		turn,
	};
}

/**
 * The model submits the harness's candidate, then ends its turn once the tool has answered. A practice whose session
 * script has answers gets the next of them for each call of a question session instead.
 */
function modelAnswer(request: unknown, answers: unknown[]): string {
	const messages = field(request, "messages");
	const answered =
		Array.isArray(messages) && messages.some((message) => field(message, "role") === "tool");
	if (answered) {
		return answerStream({ content: "Done." }, "stop");
	}
	const next = answers.shift();
	return next === undefined
		? toolCallStream("call-1", { tool: "submit_result", args: SESSION_CANDIDATE })
		: toolCallStream("call-1", { tool: "answer_question", args: next });
}

/** A model's answer that calls one tool. */
function toolCallStream(id: string, { tool, args }: z.infer<typeof scriptedToolSchema>): string {
	return answerStream(
		{
			tool_calls: [
				{
					index: 0,
					id,
					type: "function",
					function: { name: tool, arguments: JSON.stringify(args) },
				},
			],
		},
		"tool_calls",
	);
}

const urlOf = (input: string | URL | Request) =>
	input instanceof Request ? input.url : String(input);

/** The step that a model call names, or null. */
const stepHeaderOf = (init?: RequestInit) => new Headers(init?.headers).get("x-agent-step");

/** How the proxy refuses a model call, for one practice or for all of them; undefined when it takes the call. */
function refusalOf(script: SessionScript | undefined, calls: number): Response | undefined {
	const refused = script?.refusedCalls;
	if (refused !== undefined && calls >= (refused.after ?? 0)) {
		return Response.json(
			{ error: { message: refused.text } },
			{
				status: refused.status,
				headers: refused.rule === undefined ? {} : { "Hephaestus-Proxy-Refusal": refused.rule },
			},
		);
	}
	return process.env.PI_HOST_MODEL === "refuses"
		? Response.json({ error: { message: "refused" } }, { status: 400 })
		: undefined;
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
	const scripts = sessionScripts(cwd);
	const answersOf = new Map(
		Object.entries(scripts).map(([slug, script]) => [slug, [...(script.answers ?? [])]]),
	);
	const callCounts = new Map<string, number>();
	const callsOf = new Map(
		Object.entries(scripts).map(([slug, script]) => [slug, [...(script.calls ?? [])]]),
	);
	let called = 0;
	const send = globalThis.fetch;
	const stepsUrl = process.env.SANDBOX_STEPS_URL;
	const gateway = async (input: string | URL | Request, init?: RequestInit) => {
		const url = urlOf(input);
		assert.ok(url.startsWith(proxy), `the runner reached only the proxy, not ${url}`);
		const request: unknown = typeof init?.body === "string" ? parseJson(init.body) : {};
		if (url.endsWith("/start-practice")) {
			return Response.json({ practiceSlug: field(request, "practiceSlug"), current: true });
		}
		if (new URL(url).pathname.endsWith("/check-result")) {
			// Admission refuses what the practice's session script names, as a correction would answer it.
			const results = field(request, "results");
			const practiceSlug = Array.isArray(results) ? field(results[0], "practiceSlug") : undefined;
			const refusals = scripts[String(practiceSlug)]?.checkRefusals ?? [];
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
		const asked = seenByProvider(request);
		capture("model-requests", { ...asked, step: stepHeaderOf(init) });
		const before = callCounts.get(asked.slug) ?? 0;
		callCounts.set(asked.slug, before + 1);
		const refusal = refusalOf(scripts[asked.slug], before);
		if (refusal !== undefined) {
			return refusal;
		}
		const call = callsOf.get(asked.slug)?.shift();
		called += 1;
		const answer =
			call === undefined
				? modelAnswer(request, answersOf.get(asked.slug) ?? [])
				: toolCallStream(`call-${called}`, call);
		armFailingRead();
		return new Response(answer, { headers: { "content-type": "text/event-stream" } });
	};
	// The steps of a workflow go to the server of the test.
	mock.method(
		globalThis,
		"fetch",
		async (input: string | URL | Request, init?: RequestInit) =>
			unkeptStep(urlOf(input)) ??
			(stepsUrl !== undefined && urlOf(input).startsWith(stepsUrl)
				? send(input, init)
				: gateway(input, init)),
	);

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
	// PI_HOST_FIRST_COMPLETIONS=a,b: every other practice keeps its outcome until the programs of these are done.
	const firstCompletions = process.env.PI_HOST_FIRST_COMPLETIONS?.split(",");
	if (firstCompletions !== undefined) {
		const released = Promise.withResolvers<undefined>();
		process.once("message", (message) => {
			assert.equal(message, "first-programs-completed");
			process.disconnect?.();
			released.resolve(undefined);
		});
		// Keep the work real; release the later outcomes only after the first completed.
		const held = async <T>(slug: string | undefined, work: Promise<T>): Promise<T> => {
			const outcome = await work;
			if (slug === undefined || !firstCompletions.includes(slug)) {
				await released.promise;
			}
			return outcome;
		};
		const host =
			await import("../../../../../../docker/agents/practice-scripts/lib/core/program-host.ts");
		mock.module(nodePath.join(LIB, "core/program-host.ts"), {
			exports: {
				...host,
				runPracticeReview: async (...args: Parameters<typeof host.runPracticeReview>) =>
					held(args[0].inputs.practice.slug, host.runPracticeReview(...args)),
			},
		});
		const workflows =
			await import("../../../../../../docker/agents/practice-scripts/lib/core/workflow-host.ts");
		mock.module(nodePath.join(LIB, "core/workflow-host.ts"), {
			exports: {
				...workflows,
				runWorkflow: async (...args: Parameters<typeof workflows.runWorkflow>) =>
					held(args[0].assignments[0]?.practice, workflows.runWorkflow(...args)),
			},
		});
	}
	const cwd = process.env.PI_RUNNER_CWD;
	assert.ok(cwd !== undefined && cwd !== "");
	const sessions: unknown = JSON.parse(scenario);
	assert.ok(typeof sessions === "object" && sessions !== null);
	const behaviourOf = (slug: string): unknown => field(sessions, slug) ?? "submit";
	if (Object.values(sessions).includes("gateway")) {
		// A lost response is counted, not timed, so its replays need no whole second before each of them.
		await import("./short-waits.ts");
	}
	const scripts = sessionScripts(cwd);
	const contextRoot = field(
		parseJson(readFileSync(nodePath.join(cwd, "task.json"), "utf8")),
		"contextRoot",
	);
	assert.ok(typeof contextRoot === "string");
	const metadataPath = `${contextRoot}/metadata.json`;
	// A file or a repository has a tree record instead of a work record.
	const recordPath =
		!existsSync(nodePath.join(cwd, metadataPath)) &&
		existsSync(nodePath.join(cwd, contextRoot, "item.json"))
			? `${contextRoot}/item.json`
			: metadataPath;
	/** The one file that a practice's session reads. */
	const readPathOf = (slug: string) =>
		behaviourOf(slug) === "read-change"
			? "work/change/diff.patch"
			: (scripts[slug]?.reads ?? recordPath);
	mkdirSync(nodePath.join(cwd, "captured"), { recursive: true });
	// A run with a deadline or an outage to wait out gets a clock that the harness moves ahead.
	const clockRun = z
		.object({ after: z.record(z.string(), z.number().int().positive()), to: z.number() })
		.optional()
		.parse(hasText(process.env.PI_HOST_CLOCK) ? parseJson(process.env.PI_HOST_CLOCK) : undefined);
	const clock =
		clockRun !== undefined || hasText(process.env.PI_HOST_START_REFUSED)
			? startTestClock()
			: undefined;
	const captures = new Map<string, number>();
	let clockRuns = false;
	let clockStart = Date.now();
	// PI_HOST_CLOCK={"after":{"staging":1},"to":65000}: once the run has captured that many of each event, nothing but
	// waits is left, so the clock runs ahead to that many milliseconds after the start.
	const capture = (name: string, value: unknown) => {
		appendFileSync(nodePath.join(cwd, "captured", `${name}.jsonl`), `${JSON.stringify(value)}\n`);
		captures.set(name, (captures.get(name) ?? 0) + 1);
		if (
			clockRuns ||
			clock === undefined ||
			clockRun === undefined ||
			Object.entries(clockRun.after).some(([event, count]) => (captures.get(event) ?? 0) < count)
		) {
			return;
		}
		clockRuns = true;
		capture(
			"open-sessions",
			existsSync(nodePath.join(cwd, "out/runner-debug.json"))
				? field(readJsonFile(cwd, "out/runner-debug.json"), "open")
				: [],
		);
		// The caller's own wait begins in this turn of the loop.
		setImmediate(() => {
			void clock.runTo(clockStart + clockRun.to);
		});
	};
	if (clock !== undefined) {
		process.on("exit", () => capture("ended", { at: Date.now() }));
	}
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
	// first call, or for good when null. Each refusal moves the clock over the second that the runner then waits.
	const startRefusals = parseJson(process.env.PI_HOST_START_REFUSED ?? "{}");
	const refusedSince = new Map<string, number>();
	const grantedCorrections = new Map<string, string>();
	const lostChecks = new Map<string, number>();
	const checkResult = (init?: RequestInit): Response => {
		// A repeated check keeps its first grant.
		assert.ok(typeof init?.body === "string");
		const request = parseJson(init.body);
		assert.ok(isJsonObject(request));
		const { results } = request;
		assert.ok(Array.isArray(results) && results.length === 1);
		const practiceSlug = String(field(results[0], "practiceSlug"));
		capture("checked", { body: request });
		const checked = JSON.stringify(field(results[0], "candidate"));
		const script = scripts[practiceSlug];
		const refusals = script?.checkRefusals ?? [];
		const refused = refusals.length > 0;
		if (refused && !grantedCorrections.has(practiceSlug)) {
			grantedCorrections.set(practiceSlug, checked);
		}
		const lost = lostChecks.get(practiceSlug) ?? 0;
		if (lost < (script?.checkFailures ?? 0)) {
			lostChecks.set(practiceSlug, lost + 1);
			throw new TypeError("fetch failed", { cause: { code: "ECONNRESET" } });
		}
		return Response.json({
			practiceSlug,
			correctable: refused && grantedCorrections.get(practiceSlug) === checked,
			refusals,
		});
	};
	// PI_HOST_REAL_SERVER: LLM_PROXY_URL names a server that answers the runner itself.
	const answersItself = hasText(process.env.PI_HOST_REAL_SERVER);
	mock.method(globalThis, "fetch", async (input: string | URL | Request, init?: RequestInit) => {
		const url = input instanceof Request ? input.url : String(input);
		if (answersItself) {
			return realFetch(input, init);
		}
		const step = unkeptStep(url);
		if (step !== undefined) {
			return step;
		}
		if (url.endsWith("/start-practice")) {
			assert.ok(typeof init?.body === "string");
			const request = parseJson(init.body);
			assert.ok(isJsonObject(request));
			const slug = String(request.practiceSlug);
			const refusedFor = field(startRefusals, slug);
			if (refusedFor !== undefined) {
				const since = refusedSince.get(slug) ?? Date.now();
				refusedSince.set(slug, since);
				if (refusedFor === null || Date.now() - since < Number(refusedFor)) {
					capture("start-refused", { slug });
					// The refusal reaches the runner's wait before the loop turns.
					setImmediate(() => clock?.skip(1000));
					throw new TypeError("fetch failed", { cause: { code: "ECONNREFUSED" } });
				}
			}
			// PI_HOST_REPLACED: the practice whose review a newer one replaced.
			const current = slug !== process.env.PI_HOST_REPLACED;
			return Response.json({ practiceSlug: slug, current });
		}
		if (new URL(url).pathname.endsWith("/check-result")) {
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
			if (
				process.env.PI_HOST_REFUSE_UNREAD !== undefined &&
				field(nonResults[0], "practiceSlug") === process.env.PI_HOST_REFUSE_UNREAD
			) {
				return Response.json({}, { status: 422 });
			}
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
			async function inspectShell(slug: string) {
				const shellCommand = scripts[slug]?.bash ?? process.env.PI_HOST_BASH_COMMAND;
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

			/** Reads the session's scanned file, when its script names one, with the reader that the runner registered. */
			const scanAssigned = async (slug: string) => {
				const scanned = scripts[slug]?.scanReads;
				if (scanned === undefined) {
					return;
				}
				const read = options.customTools.find((tool) => tool.name === "read");
				assert.ok(read, "the governed scan reader is registered");
				capture("scan-read", {
					slug,
					reply: await read.execute("scan-read", { path: scanned }),
				});
			};

			const submitCandidate = async (sent: unknown, slug: string, allowFailure: boolean) => {
				try {
					let argumentsToSubmit = submit.prepareArguments?.(sent) ?? sent;
					if (scripts[slug]?.scanReads !== undefined) {
						const sentArguments = z
							.record(z.string(), z.json())
							.parse(parseJson(JSON.stringify(argumentsToSubmit)));
						argumentsToSubmit = validateToolArguments(
							{ name: submit.name, description: "", parameters: submit.parameters },
							{ type: "toolCall", id: "submit", name: submit.name, arguments: sentArguments },
						);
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
				const script = scripts[slug];
				const candidates: unknown[] = script?.submits ?? [
					hasText(process.env.PI_HOST_SESSION_CANDIDATE)
						? parseJson(process.env.PI_HOST_SESSION_CANDIDATE)
						: SESSION_CANDIDATE,
				];
				const [candidate] = candidates;
				if (script?.drafts === true) {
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
					await submitCandidate(sent, slug, candidates.length > 1);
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
							capture("idle-waits", { slug: sessionSlug });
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
						if (behaviour === "unreachable") {
							emit({
								type: "message_end",
								message: {
									role: "assistant",
									stopReason: "error",
									content: [],
									errorMessage: "Provider unavailable",
								},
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
						await inspectShell(slug);
						const readPath = readPathOf(slug);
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
						await scanAssigned(slug);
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
	clockStart = Date.now();
	await runReviewJob();
}
