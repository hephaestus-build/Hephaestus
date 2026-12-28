import { mkdir, mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import {
	createAssistantMessageEventStream,
	getCurrentTools,
	normalizeContext,
} from "@earendil-works/pi-ai";
import {
	type AgentSession,
	createCodemodeExtension,
	type ExtensionFactory,
	ModelRuntime,
	SessionManager,
	type ToolDefinition,
} from "@earendil-works/pi-coding-agent";

import type { RunContext } from "./driver.ts";
import {
	gatewayConnectionFailure,
	GATEWAY_RECONNECT_MS,
	PROXY_REFUSAL_HEADER,
} from "./gateway-connection.ts";
import { providerFailure } from "./pi-model-failure.ts";
import {
	loadProviderConfig,
	PRACTICE_HEADER,
	type ProviderConfig,
	registerRunProvider,
	STEP_HEADER,
	submissionExtension,
} from "./pi-provider.ts";
import { openRunSession } from "./pi-session.ts";
import { answerArguments } from "./pi-tool-validation.ts";
import { AWAY_MS, reviewRedactor } from "./review-server.ts";
import { reviewTools } from "./review-tools.ts";
import {
	AttemptEndedError,
	AwayError,
	type AgentTask,
	type Failure,
	type RunAgent,
} from "./work/practice-scripts/host/contract.ts";
import type { Json } from "./work/practice-scripts/lib/workflow.ts";

const ANSWER = "answer";
type Stream = AgentSession["agent"]["streamFunction"];

class AgentRunError extends Error {
	override name = "AgentRunError";
	constructor(message: string, reason: Failure["reason"] = "MODEL_FAILED") {
		super(message, { cause: { reason, message } satisfies Failure });
	}
}

interface AgentOptions {
	folder: string;
	agentDir: string;
	index: ReadonlyMap<string, string>;
	gateway: RunContext["gateway"];
	answerBytes: number;
	stream?: Stream;
	awayMs?: number;
}

/** Failed partial streams never reach the session or execute a tool. */
async function readResponse(incoming: Awaited<ReturnType<Stream>>, progress?: () => void) {
	for await (const event of incoming) {
		if (event.type !== "error") {
			progress?.();
		}
	}
	return incoming.result();
}

function modelConfiguration(folder: string, task: AgentTask): ProviderConfig {
	// The capture names the strong model. It also serves quick calls until a workspace can set both.
	const config = loadProviderConfig(folder);
	if (config === null) {
		throw new AgentRunError("The review has no model");
	}
	const efforts = { low: "LOW", medium: "MEDIUM", high: "HIGH" } as const;
	return {
		...config,
		reasoningEffort: config.reasoningEffort === undefined ? undefined : efforts[task.effort],
	};
}

export function reviewAgent(options: AgentOptions): RunAgent {
	const redact = reviewRedactor(options.gateway.headers);
	return async (task) => {
		try {
			task.signal.throwIfAborted();
			const scratch = await mkdtemp(path.join(tmpdir(), "review-agent-"));
			const cwd = path.join(scratch, "capture");
			const outputs = new Set<string>();
			try {
				await mkdir(cwd);
				return await runInView(task, scratch, cwd, outputs);
			} finally {
				await Promise.allSettled([
					rm(scratch, { recursive: true, force: true }),
					...[...outputs].map(async (file) => rm(file, { force: true })),
				]);
			}
		} catch (error) {
			if (
				error instanceof AttemptEndedError ||
				error instanceof AwayError ||
				error instanceof AgentRunError
			) {
				throw error;
			}
			if (task.signal.aborted) {
				const reason: unknown = task.signal.reason;
				if (reason instanceof AttemptEndedError || reason instanceof AwayError) {
					throw reason;
				}
				throw new AgentRunError("The task stopped before the agent could answer", "TIME");
			}
			throw new AgentRunError("The agent could not complete its task");
		}
	};

	async function runInView(task: AgentTask, scratch: string, cwd: string, outputs: Set<string>) {
		const config = modelConfiguration(options.folder, task);
		const runtime = await ModelRuntime.create({
			authPath: `${options.agentDir}/auth.json`,
			modelsPath: null,
			allowModelNetwork: false,
		});
		if (!registerRunProvider(runtime, config, options.gateway)) {
			throw new AgentRunError("The review model could not be registered");
		}
		const model = runtime.getModel("hephaestus", config.modelId);
		if (model === undefined || task.maxModelCalls < 1) {
			throw new AgentRunError("The agent cannot make a model call");
		}

		let calls = 0;
		let tokens = 0;
		let accepted: { value: Json } | undefined;
		let stopped: Error | undefined;
		const stop = new AbortController();
		const signal = AbortSignal.any([task.signal, stop.signal]);
		const tools = await reviewTools(
			options.folder,
			cwd,
			scratch,
			outputs,
			options.index,
			{ ...task, signal },
			redact,
		);
		const { schema } = task;
		if (schema !== undefined) {
			if (schema === null || typeof schema !== "object" || Array.isArray(schema)) {
				throw new AgentRunError("The answer tool needs a JSON Schema object");
			}
			const prepare = answerArguments(schema);
			const answerTool: ToolDefinition = {
				name: ANSWER,
				label: "Answer",
				description: "Submit the complete answer for this task.",
				parameters: schema,
				exposure: "model-only",
				executionMode: "sequential",
				prepareArguments: prepare,
				execute: async (_id, value) => {
					if (accepted !== undefined) {
						throw new Error("The agent already answered");
					}
					signal.throwIfAborted();
					const answer = prepare(value);
					if (Buffer.byteLength(JSON.stringify(answer)) > options.answerBytes) {
						throw new Error("The answer is too large. Send a shorter answer");
					}
					let result: Awaited<ReturnType<AgentTask["answer"]>>;
					try {
						result = await task.answer(answer);
					} catch (error) {
						stopped = error instanceof Error ? error : new AgentRunError("The answer check stopped");
						stop.abort(stopped);
						throw new Error("The answer check stopped", { cause: error });
					}
					if ("refused" in result) {
						throw new Error(redact(result.refused));
					}
					accepted = { value: result.accepted };
					return {
						content: [{ type: "text", text: "Answer accepted." }],
						details: {},
						terminate: true,
					};
				},
			};
			tools.push(answerTool);
		}
		const answering = () => calls >= task.maxModelCalls || accepted !== undefined || signal.aborted;
		const guards: ExtensionFactory = (pi) => {
			pi.on("tool_call", ({ toolName }) =>
				answering() && toolName !== ANSWER
					? { block: true, reason: "Only the answer is allowed now." }
					: undefined,
			);
		};
		const { session } = await openRunSession(
			{ cwd, agentDir: options.agentDir },
			{
				modelRuntime: runtime,
				model,
				thinkingLevel: config.reasoningEffort === undefined ? "off" : task.effort,
				systemPrompt: task.system,
				tools: [...tools.map(({ name }) => name), ...(task.reads === false ? [] : ["codemode"])],
				customTools: tools,
				extensions: [
					guards,
					...(task.reads === false ? [] : [createCodemodeExtension({ mode: "on", models: false })]),
					submissionExtension(config, () => (schema !== undefined && answering() ? ANSWER : null)),
				],
				settings: { compaction: { enabled: false }, retry: { enabled: false }, transport: "sse" },
				sessionManager: SessionManager.inMemory(cwd),
			},
		);
		const stream = options.stream ?? session.agent.streamFunction;
		session.agent.streamFunction = async (requestModel, context, request) => {
			signal.throwIfAborted();
			if (calls >= task.maxModelCalls) {
				stopped = new AgentRunError("The agent reached its model call limit without an answer");
				throw stopped;
			}
			calls += 1;
			const modelContext = normalizeContext({
				systemPrompt: task.system,
				messages: context.messages.filter(({ role }) => role !== "system"),
				tools: getCurrentTools(context.messages).filter(
					({ name }) => !answering() || name === ANSWER,
				),
			});
			const active =
				request?.signal === undefined ? signal : AbortSignal.any([signal, request.signal]);
			const away = new AbortController();
			const patience = AbortSignal.any([active, away.signal]);
			const idle = setTimeout(() => away.abort(), options.awayMs ?? AWAY_MS).unref();
			let retrying = false;
			const transport = request?.fetch ?? globalThis.fetch;
			let refusal: string | null = null;
			const currentRefusal = () => refusal;
			const fetchModel: typeof fetch = async (input, init) => {
				const response = await transport(input, { ...init, signal: patience, redirect: "error" });
				refusal = response.headers.get(PROXY_REFUSAL_HEADER);
				return response;
			};
			try {
				for (;;) {
					refusal = null;
					try {
						const incoming = await stream(requestModel, modelContext, {
							...request,
							headers: {
								...request?.headers,
								[STEP_HEADER]: task.call,
								...(task.practice === undefined ? {} : { [PRACTICE_HEADER]: task.practice }),
							},
							fetch: fetchModel,
							signal: patience,
							maxRetries: 0,
						});
						const message = await readResponse(
							incoming,
							retrying
								? undefined
								: () => {
										idle.refresh();
									},
						);
						tokens += message.usage.totalTokens;
						active.throwIfAborted();
						const code = currentRefusal();
						const problem = providerFailure(message);
						if (problem.ended || code === "ATTEMPT_ENDED") {
							throw new AttemptEndedError();
						}
						if (code === "BUDGET" || code === "BUDGET_HELD") {
							throw new AwayError("BUDGET");
						}
						if (
							message.stopReason !== "error" &&
							message.stopReason !== "aborted" &&
							message.stopReason !== "pending" &&
							message.stopReason !== "deferred"
						) {
							const output = createAssistantMessageEventStream();
							output.push({ type: "done", message, reason: message.stopReason });
							return output;
						}
						if (!away.signal.aborted && !problem.retry && code !== "CONTEXT_BUSY") {
							throw new AgentRunError("The provider could not answer this task");
						}
					} catch (error) {
						active.throwIfAborted();
						if (!away.signal.aborted && gatewayConnectionFailure(error) === undefined) {
							throw error;
						}
					}
					retrying = true;
					await sleep(GATEWAY_RECONNECT_MS, undefined, { signal: patience }).catch(() => undefined);
					active.throwIfAborted();
					if (away.signal.aborted) {
						throw new AwayError("PROVIDER_UNAVAILABLE");
					}
				}
			} catch (error) {
				stopped = error instanceof Error ? error : new AgentRunError("The provider request stopped");
				throw stopped;
			} finally {
				clearTimeout(idle);
			}
		};

		const abortSession = async () => {
			try {
				await session.abort();
			} catch {
				// The outstanding prompt reports its own failure.
			}
		};
		const abort = () => {
			void abortSession();
		};
		signal.addEventListener("abort", abort);
		try {
			const prompt = async (text: string) => {
				signal.throwIfAborted();
				await session.prompt(text, { expandPromptTemplates: false });
				if (stopped !== undefined) {
					throw stopped;
				}
				signal.throwIfAborted();
			};
			await prompt(task.prompt);
			if (schema !== undefined && accepted === undefined && calls < task.maxModelCalls) {
				await prompt("Call the answer tool with your complete answer.");
			}
			if (accepted !== undefined) {
				return { answer: accepted.value, tokens };
			}
			if (schema !== undefined) {
				throw new AgentRunError("The agent ended without an accepted answer");
			}
			const answer =
				session.messages
					.findLast((message) => message.role === "assistant")
					?.content.flatMap((part) => (part.type === "text" ? [part.text] : []))
					.join("\n") ?? "";
			if (!answer.trim()) {
				throw new AgentRunError("The agent ended without a text answer");
			}
			if (Buffer.byteLength(answer) > options.answerBytes) {
				throw new AgentRunError("The answer is too large", "LIMIT");
			}
			return { answer: redact(answer), tokens };
		} finally {
			signal.removeEventListener("abort", abort);
			await abortSession();
			session.dispose();
		}
	}
}
