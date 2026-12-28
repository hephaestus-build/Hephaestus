import { mkdir, mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";

import {
	type AssistantMessage,
	createAssistantMessageEventStream,
	getCurrentTools,
	normalizeContext,
	type ToolCall,
} from "@earendil-works/pi-ai";
import {
	createCodemodeExtension,
	type ExtensionFactory,
	ModelRuntime,
	SessionManager,
	type ToolDefinition,
} from "@earendil-works/pi-coding-agent";

import { z } from "zod";
import type { RunContext } from "./driver.ts";
import { type ModelClock, type ModelStream, providerCalls } from "./pi-model-call.ts";
import {
	loadProviderConfig,
	PRACTICE_HEADER,
	type ProviderConfig,
	registerRunProvider,
	STEP_HEADER,
	submissionExtension,
} from "./pi-provider.ts";
import { openRunSession } from "./pi-session.ts";
import { answerArguments, object } from "./pi-tool-validation.ts";
import { reviewRedactor } from "./review-server.ts";
import { type ReviewToolSet, reviewTools } from "./review-tools.ts";
import {
	AttemptEndedError,
	AwayError,
	type AgentTask,
	type Failure,
	type RunAgent,
} from "./work/practice-scripts/host/contract.ts";

import type { Json } from "./work/practice-scripts/lib/workflow.ts";

const ANSWER = "answer";
const SHORTER = "Give a shorter one.";

function lastText(content: AssistantMessage["content"]) {
	return content.flatMap((part) => (part.type === "text" ? [part.text] : [])).join("\n");
}

function jsonForJournal(value: unknown): Json {
	return z.json().safeParse(value).data ?? null;
}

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
	stream?: ModelStream;
	clock?: ModelClock;
	toolSet?: ReviewToolSet;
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
		reasoningEffort: task.effort === null ? undefined : efforts[task.effort],
	};
}

export function reviewAgent(options: AgentOptions): RunAgent {
	const redact = reviewRedactor(options.gateway.headers);
	const callProvider = providerCalls(options.clock);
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
		const toolSet = task.toolSet ?? options.toolSet ?? "six";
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
		let contextTokens = 0;
		let textTurn = false;
		let cuts = 0;
		let includeAnswerOnly = false;
		let answerCount = 0;
		let answerRefusal: string | undefined;
		let accepted: { value: Json } | undefined;
		let stopped: Error | undefined;
		const stop = new AbortController();
		const signal = AbortSignal.any([task.signal, stop.signal]);
		const taskWithSignal: AgentTask = {
			...task,
			signal,
			run: async (program) => {
				try {
					return await task.run(program);
				} catch (error) {
					if (error instanceof AttemptEndedError || error instanceof AwayError) {
						stopped = error;
						stop.abort(error);
					}
					throw error;
				}
			},
		};
		const tools = await reviewTools(
			options.folder,
			cwd,
			scratch,
			outputs,
			options.index,
			taskWithSignal,
			redact,
			toolSet,
		);
		const { schema } = task;
		let answerInput: ReturnType<typeof answerArguments> | undefined;
		if (schema !== undefined) {
			if (schema === null || typeof schema !== "object" || Array.isArray(schema)) {
				throw new AgentRunError("The answer tool needs a JSON Schema object");
			}
			const input = answerArguments(schema);
			answerInput = input;
			const answerTool: ToolDefinition = {
				name: ANSWER,
				label: "Answer",
				description: "Submit the complete answer for this task.",
				// Pi coerces arguments against this schema. The advertised schema is for the model.
				parameters: { type: "object" },
				exposure: "model-only",
				executionMode: "sequential",
				execute: async (_id, value) => {
					if (accepted !== undefined) {
						throw new Error("The agent already answered");
					}
					signal.throwIfAborted();
					const reject = (reason: string): never => {
						const raw = object(value)?.answer ?? value;
						task.refuse({ answer: jsonForJournal(raw), reason });
						throw new Error(reason);
					};
					if (answerRefusal !== undefined) {
						return reject(answerRefusal);
					}
					let answer: Json;
					try {
						answer = input.parse(value);
					} catch (error) {
						return reject(
							error instanceof Error ? error.message : "The answer arguments are invalid.",
						);
					}
					if (Buffer.byteLength(JSON.stringify(answer)) > options.answerBytes) {
						return reject("The answer is too large. Send a shorter answer.");
					}
					let result: Awaited<ReturnType<AgentTask["answer"]>>;
					try {
						result = await task.answer(answer);
					} catch (error) {
						stopped =
							error instanceof Error ? error : new AgentRunError("The answer check stopped");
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
		const recordTool = (
			tool: string,
			input: Record<string, unknown>,
			result: "WHOLE" | "PART" | "ERROR",
		) => {
			const on =
				[input.program, input.command, input.pattern, input.path, input.code].find(
					(value): value is string => typeof value === "string",
				) ?? "";
			task.did({ tool, on: redact(on), result });
		};
		const guards: ExtensionFactory = (pi) => {
			pi.on("tool_call", ({ toolName }) =>
				(includeAnswerOnly || answerCount > 0 || signal.aborted) && toolName !== ANSWER
					? { block: true, reason: "Only the answer is allowed now." }
					: undefined,
			);
			pi.on("tool_result", ({ toolName, input, isError, details }) => {
				if (toolName === ANSWER) {
					return;
				}
				const result = object(details)?.whole === true ? "WHOLE" : "PART";
				recordTool(toolName, input, isError ? "ERROR" : result);
			});
		};
		const codemode = toolSet === "six" && task.reads !== false;
		const { session } = await openRunSession(
			{ cwd, agentDir: options.agentDir },
			{
				modelRuntime: runtime,
				model,
				thinkingLevel: task.effort ?? "off",
				systemPrompt: task.system,
				tools: [...tools.map(({ name }) => name), ...(codemode ? ["codemode"] : [])],
				customTools: tools,
				extensions: [
					guards,
					...(codemode ? [createCodemodeExtension({ mode: "on", models: false })] : []),
					submissionExtension(config, () =>
						schema !== undefined && includeAnswerOnly ? ANSWER : null,
					),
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
			includeAnswerOnly =
				schema !== undefined &&
				(calls > task.maxModelCalls - 3 ||
					textTurn ||
					cuts > 0 ||
					contextTokens > requestModel.contextWindow * 0.85);
			const available = getCurrentTools(context.messages);
			const answerTool = available.find(({ name }) => name === ANSWER);
			const modelTools = includeAnswerOnly ? [] : available.filter(({ name }) => name !== ANSWER);
			if (answerInput !== undefined && answerTool !== undefined) {
				modelTools.push({ ...answerTool, parameters: answerInput.parameters });
			}
			const modelContext = normalizeContext({
				systemPrompt: task.system,
				messages: context.messages.filter(({ role }) => role !== "system"),
				tools: modelTools,
			});
			const active =
				request?.signal === undefined ? signal : AbortSignal.any([signal, request.signal]);
			try {
				const message = await callProvider(
					stream,
					requestModel,
					modelContext,
					{
						...request,
						headers: {
							...request?.headers,
							[STEP_HEADER]: task.call,
							...(task.practice === undefined ? {} : { [PRACTICE_HEADER]: task.practice }),
						},
						signal: active,
					},
					({ usage }) => {
						tokens += usage.totalTokens;
					},
				);
				const { usage } = message;
				contextTokens = usage.input + usage.cacheRead + usage.cacheWrite + usage.output;
				const answers = message.content.filter(
					(part): part is ToolCall => part.type === "toolCall" && part.name === ANSWER,
				);
				answerCount = answers.length;
				answerRefusal = answerCount > 1 ? "Give one answer per message." : undefined;
				const cut = message.stopReason === "length";
				cuts = cut ? cuts + 1 : 0;
				if (cut && answers.length === 0) {
					task.refuse({ answer: lastText(message.content), reason: SHORTER });
				}
				if (cuts > 1) {
					for (const answer of answers) {
						task.refuse({ answer: jsonForJournal(answer.arguments.answer), reason: SHORTER });
					}
					throw new AgentRunError(SHORTER);
				}
				if (cut) {
					answerRefusal = SHORTER;
				}
				for (const answer of answers) {
					if (answer.argumentsError !== undefined) {
						answerRefusal ??= "Send the answer as valid JSON.";
						// Pi would reject the arguments before our answer tool could record the refusal.
						delete answer.argumentsError;
					}
				}
				if (cut || answerCount > 0) {
					message.content = message.content.filter((part) => {
						if (part.type !== "toolCall" || part.name === ANSWER) {
							return true;
						}
						recordTool(part.name, part.arguments, "ERROR");
						return false;
					});
				}
				const toolsCalled = message.content.some((part) => part.type === "toolCall");
				textTurn = !toolsCalled;
				const reason = toolsCalled ? "toolUse" : "stop";
				message.stopReason = reason;
				const output = createAssistantMessageEventStream();
				output.push({ type: "done", message, reason });
				return output;
			} catch (error) {
				stopped =
					error instanceof Error ? error : new AgentRunError("The provider request stopped");
				throw stopped;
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
			if (cuts > 0 && accepted === undefined && calls < task.maxModelCalls) {
				await prompt(SHORTER);
			}
			if (schema !== undefined && accepted === undefined && calls < task.maxModelCalls) {
				await prompt("Call the answer tool with your complete answer.");
			}
			if (cuts > 0 && accepted === undefined) {
				throw new AgentRunError(SHORTER);
			}
			if (accepted !== undefined) {
				return { answer: accepted.value, tokens };
			}
			if (schema !== undefined) {
				throw new AgentRunError("The agent ended without an accepted answer");
			}
			const finalMessage = session.messages.findLast((message) => message.role === "assistant");
			const answer = lastText(finalMessage?.content ?? []);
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
