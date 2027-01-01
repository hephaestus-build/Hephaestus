import {
	defineDoc,
	defineExtension,
	defineTask,
	defineTool,
	LiveDoc,
	GenerationTask,
	ToolTask,
	AssistantEntry,
	hook,
	UserEntry,
	SubmissionSettled,
	type Harness,
	type TaskId,
	type EntryId,
	type Tx,
	type ConversationId,
} from "@earendil-works/pi-durable";
import { obj, str } from "@earendil-works/pi-schema";
import { z } from "zod";
import type { Envelope } from "#src/contract/session.ts";
import { readText } from "#src/reads.ts";
import { cause as source } from "#src/schema.ts";
import { sha } from "#src/transport.ts";
import { cx } from "./index.ts";
import { offers, parts, type Java } from "./java.ts";
import { results, readWork, workTools } from "./reads.ts";
import { RefusedError } from "./refused.ts";
import { character, practiceTool, report } from "./tools.ts";

const rounds = 4;
const instructions = `${character}
Answer the person in the current thread with your final text. Use the supplied item reference directly. Check earlier feedback before you answer. Never report success without a receipt. To leave the question unanswered, call end and give the reason.`;

interface Question {
	turn: string;
	cause: Envelope["cause"];
	item: string;
	message: string;
	address: { part: string; member: string; version: string };
	thread: string;
	version: string;
	seen: number;
	stopped?: true;
}
const admissions = defineDoc<{ requests: Record<string, { id: TaskId; digest: string }> }>({
	kind: "session.questions",
	version: 1,
	scope: "conversation",
	history: "latest",
	fork: "initial",
	initial: () => ({ requests: {} }),
	checkpointWhen: () => false,
});
const questionEntry = z.object({
	kind: z.literal("session.question"),
	data: z.object({ turn: z.uuid(), cause: source, thread: z.string() }),
});
// A follow-up can already be queued. Only the placed submission owns this tool call.
export async function activeQuestion(tx: Tx, room: ConversationId) {
	const { run } = await tx.doc(LiveDoc, room);
	const id = run?.inputs.at(-1);
	const submission = id === undefined ? undefined : await tx.submission(id);
	if (submission?.type !== "input" || submission.status !== "placed") {
		throw new Error("Missing question");
	}
	const { data } = questionEntry.parse(await tx.entry(submission.entry));
	if (submission.requestId !== data.cause.id) {
		throw new Error("Wrong question");
	}
	return data;
}

const receipt = z.strictObject({
	state: z.enum(["missing", "pending", "confirmed", "unconfirmed", "stopped"]),
	nativeId: z.string().optional(),
});

async function question(java: Java, { item, address, cause, turn }: Question) {
	// A comment can have a version and a member independent of the item and reply destination.
	const input = { item: `item:${item}`, ...address };
	const result = await java.call("open", { input, cause, turn }, results.open);
	if (
		result.state !== "opened" ||
		result.item !== input.item ||
		result.part !== input.part ||
		result.member !== input.member ||
		result.version !== input.version ||
		result.cursor !== undefined ||
		result.gap !== undefined ||
		result.content.length === 0
	) {
		return;
	}
	const { offers: available } = await java.call("offers", {}, offers);
	const replies = available.filter((offer) => offer.operation === "REPLY");
	if (replies.length === 1 && replies[0] !== undefined) {
		return { content: readText(result), action: replies[0].name };
	}
}

async function reply(
	java: Java,
	{ cause, message, thread, seen }: Question,
	name: string,
	text: string,
	signal: AbortSignal,
) {
	const key = `reply:${cause.id}`;
	// Pi committed the answer. After a lost acknowledgment the outbox may already own it.
	const status = await java.call("receipt", { key }, receipt);
	if (signal.aborted || status.state !== "missing") {
		return;
	}
	await java.together("say", key, {
		item: parts(java.address).subject,
		by: java.address,
		key,
		kind: "tell",
		covers: [],
		dependsOn: ["revision", `thread:${thread}`],
		seen,
		text,
		action: { name, input: { text, message, thread } },
	});
}
type Phase =
	| { phase: "submit" | "confirm" }
	| { phase: "settle"; action: string }
	| { phase: "reply"; action: string; answer: EntryId };
export function questions(java: Java) {
	const confirm = defineTask<Question, Phase, null>({
		name: "session.question",
		version: 1,
		initial: ({ stopped }) => ({ phase: stopped === true ? "confirm" : "submit" }),
		phases: {
			async submit(task, runtime, ctx) {
				const room = await runtime.conversation(runtime.conversationId, ctx);
				if (!room) {
					throw new Error("Missing conversation");
				}
				const { cause, message, thread, version } = task.input;
				let opened: Awaited<ReturnType<typeof question>>;
				try {
					opened = await question(java, task.input);
				} catch (error) {
					if (!(error instanceof RefusedError || error instanceof z.ZodError)) {
						return runtime.sleepUntil(runtime.now() + 1000, task.state.checkpoint, ctx);
					}
				}
				if (opened === undefined) {
					return runtime.commit(
						() => ({ status: "running", checkpoint: { phase: "confirm" } }),
						ctx,
					);
				}
				await runtime.commit(async (tx) => {
					await room.admit(tx, {
						type: "input",
						requestId: cause.id,
						content: opened.content,
						entry: {
							kind: "session.question",
							data: { turn: task.input.turn, cause: { ...cause }, message, thread, version },
						},
						whenBusy: "followUp",
						notify: { taskId: task.id, key: "end" },
					});
					return {
						status: "sleeping",
						signals: [SubmissionSettled.key("end")],
						checkpoint: { phase: "settle", action: opened.action },
					};
				}, ctx);
			},
			async settle(task, runtime, ctx) {
				const signal = await runtime.readSignal(SubmissionSettled, "end", ctx);
				if (signal?.kind !== "value") {
					throw new Error("Missing settlement");
				}
				const end = signal.value;
				await runtime.commit(
					() => ({
						status: "running",
						checkpoint:
							end.type === "input" && end.status === "done"
								? { phase: "reply", answer: end.answer, action: task.state.checkpoint.action }
								: { phase: "confirm" },
					}),
					ctx,
				);
			},
			async reply(task, runtime, ctx) {
				const entry = await runtime.entry(task.state.checkpoint.answer, ctx);
				const answer = entry?.model?.find((m) => m.role === "assistant");
				if (answer?.stopReason === "stop") {
					const text = answer.content
						.filter((block) => block.type === "text")
						.map((block) => block.text)
						.join("")
						.trim();
					if (text) {
						try {
							await reply(java, task.input, task.state.checkpoint.action, text, runtime.signal);
						} catch (error) {
							if (!(error instanceof RefusedError)) {
								return runtime.sleepUntil(runtime.now() + 1000, task.state.checkpoint, ctx);
							}
						}
					}
				}
				await runtime.commit(() => ({ status: "running", checkpoint: { phase: "confirm" } }), ctx);
			},
			async confirm(task, runtime, ctx) {
				const { id } = task.input.cause;
				try {
					// An already withdrawn delivery has no row to update.
					await java.call(
						"decided",
						{ id, turn: task.input.turn },
						z.strictObject({ recorded: z.boolean() }),
						id,
					);
				} catch (error) {
					if (!(error instanceof RefusedError)) {
						return runtime.sleepUntil(runtime.now() + 1000, task.state.checkpoint, ctx);
					}
				}
				await runtime.commit(
					() => ({ status: "terminal", outcome: { status: "completed", result: null } }),
					ctx,
				);
			},
		},
		abort: async (task, runtime, ctx) =>
			runtime.commit(async (tx) => {
				// Stop the answer, but still clear the acknowledgment if Java is down.
				await tx.createTask(
					confirm,
					{ ...task.input, stopped: true },
					{
						ownership: { kind: "conversation" },
						background: true,
					},
				);
				return { status: "terminal", outcome: { status: "aborted" } };
			}, ctx),
	});
	const extension = defineExtension({
		name: "questions",
		tasks: [confirm],
		hooks: [
			hook(ToolTask, {
				async afterTool(_call, result, api, ctx) {
					const live = await api.snapshot(LiveDoc, api.conversationId, ctx);
					const first = live?.run?.first;
					if (first === undefined || live?.run?.turns === rounds) {
						return;
					}
					// A continuation resets Pi's turn counter. Count the committed answers
					// from the original input, including the empty one, before asking again.
					const page = await api.entries({ minEntryId: first }, 32, undefined, ctx);
					if (
						page.next !== undefined ||
						page.items.filter((entry) => entry.kind === AssistantEntry.kind).length >= rounds
					) {
						return { ...result, control: { ...result.control, terminate: true } };
					}
				},
			}),
			hook(GenerationTask, {
				async beforeRequest({ messages }, api, ctx) {
					const live = await api.snapshot(LiveDoc, api.conversationId, ctx);
					const first = live?.run?.first;
					if (first === undefined) {
						return;
					}
					const { data } = questionEntry.parse(await api.entry(first, ctx));
					const { offers: available } = await java.call("offers", {}, offers);
					// The same comment may be offered for editing and removal. Show it once,
					// only in its thread, without keeping a second copy in Pi's history.
					const earlier = new Map<string, { at: string; text: string }>();
					for (const { own } of available) {
						for (const { key, thread, at, text } of own) {
							if (thread === data.thread && text !== undefined) {
								earlier.set(key, { at, text });
							}
						}
					}
					if (earlier.size === 0) {
						return;
					}
					const current = messages.findLastIndex((message) => message.role === "user");
					const feedback = {
						role: "user" as const,
						content: JSON.stringify({ earlierFeedback: [...earlier.values()] }),
						timestamp: Date.parse(data.cause.at),
					};
					return { messages: messages.toSpliced(Math.max(current, 0), 0, feedback) };
				},
				async onYield(answer, api, ctx) {
					if (
						answer.stopReason !== "stop" ||
						answer.content.some((block) => block.type === "text" && block.text.trim().length > 0)
					) {
						return;
					}
					const live = await api.snapshot(LiveDoc, api.conversationId, ctx);
					const run = live?.run;
					if (run?.first === undefined || run.turns >= rounds - 1) {
						return;
					}
					// Pi resets the tool limit on continuation. Its user entry survives a restart.
					const page = await api.entries({ minEntryId: run.first }, 32, undefined, ctx);
					if (
						page.next !== undefined ||
						page.items.some((entry) => entry.kind === UserEntry.kind)
					) {
						return;
					}
					return {
						kind: "continue",
						continue: "Your answer was empty. Answer the question or call end and give the reason.",
					};
				},
			}),
		],
		tools: [
			practiceTool(java),
			...workTools(async (op, input, api) => {
				const active = await api.commit(async (tx) => activeQuestion(tx, api.conversationId), cx);
				return readWork(java, active, op, input, api);
			}),
			defineTool({
				name: "end",
				description: "End this turn without sending an answer. Give the reason.",
				parameters: obj({ reason: str({ minLength: 1, maxLength: 512, pattern: String.raw`\S` }) }),
				replay: "safe",
				execute: async () => report("The turn ended.", true),
			}),
		],
	});
	return {
		extension,
		settings: { followUpMode: "one-at-a-time", afterFailedRun: "continue" } as const,
		async admit(session: Harness, event: Envelope) {
			const { body, cause, to } = event;
			if (
				body.kind !== "wake" ||
				(body.effect !== "TURN" && body.effect !== "CLARIFY") ||
				to !== java.address ||
				body.item === undefined ||
				to !== `shared:${body.item}` ||
				body.message === undefined ||
				body.messagePart === undefined ||
				body.messageMember === undefined ||
				body.messageVersion === undefined ||
				body.thread === undefined ||
				body.version === undefined ||
				body.seen === undefined ||
				!z.uuid().safeParse(cause.id).success
			) {
				return "invalid";
			}
			const { item, message, thread, version, seen } = body;
			const address = {
				part: body.messagePart,
				member: body.messageMember,
				version: body.messageVersion,
			};
			const input = {
				turn: crypto.randomUUID(),
				cause,
				item,
				message,
				address,
				thread,
				version,
				seen,
			};
			const digest = await sha(JSON.stringify(event));
			const room = await session.root(cx, {
				agent: {
					model: { provider: "gw", modelId: "question" },
					instructions,
					extensions: [extension],
					maxTurns: rounds,
				},
			});
			return room.commit(async (tx) => {
				const state = await tx.doc(admissions, room.id);
				const old = state.requests[cause.id];
				if (old) {
					return old.digest === digest ? old.id : "conflict";
				}
				const id = await tx.createTask(confirm, input, {
					ownership: { kind: "conversation" },
					background: true,
				});
				state.requests[cause.id] = { id, digest };
				return id;
			}, cx);
		},
	};
}
