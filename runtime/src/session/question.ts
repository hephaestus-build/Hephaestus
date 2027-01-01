import type { Context } from "@earendil-works/chord/context";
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
	type HookApi,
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
import { preferencesText } from "#src/together/render.ts";
import type { Conversations } from "./conversations.ts";
import { cx } from "./index.ts";
import { offers, parts, type Java } from "./java.ts";
import { results, readWork, workTools } from "./reads.ts";
import { RefusedError } from "./refused.ts";
import { character, practiceTool, report, shownItems } from "./tools.ts";

export const questionRequests = 6;
const instructions = `${character}
The open message is the question. Its version can differ from the work version. Use it and the supplied feedback directly. Do not fetch them again.
When someone asks why a Check gave feedback, explain the reason from the supplied finding alone. Attribute it to the Check.
For a comparison with a linked decision, start with two calls together. Follow the link from the declared source part and open the changed work. Then open the linked part. If the link gives an incomplete result without a target, report the gap. Do not retry the link or ask for a copy.
Give the answer in this thread as final text. Aim for three sentences. Link to the work that supports your answer. Cite a passage by placeName. Leave item, member, place and version IDs out of the answer. Omit all details of sources you could not open. Never report success without a receipt.
Use at most ${questionRequests} requests including your answer. To leave the question unanswered, call end and give the reason.`;

// A continuation resets Pi's turn counter. Committed answers include the empty one.
async function answered(api: HookApi, ctx: Context) {
	const live = await api.snapshot(LiveDoc, api.conversationId, ctx);
	const first = live?.run?.first;
	if (first === undefined) {
		return questionRequests;
	}
	const page = await api.entries({ minEntryId: first }, 32, undefined, ctx);
	return page.next === undefined
		? page.items.filter((entry) => entry.kind === AssistantEntry.kind).length
		: questionRequests;
}
const payloadWithTools = z.looseObject({
	messages: z.array(z.unknown()),
	tools: z.array(z.looseObject({ function: z.looseObject({ name: z.string() }) })),
});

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
const admissions = defineDoc<{
	requests: Record<string, { digest: string; position: TaskId }>;
}>({
	kind: "session.questions",
	version: 1,
	scope: "session",
	initial: () => ({ requests: {} }),
	checkpointWhen: () => false,
});
const questionEntry = z.object({
	kind: z.literal("session.question"),
	data: z.object({
		turn: z.uuid(),
		cause: source,
		thread: z.string(),
		action: z.string(),
		repair: z.boolean(),
		version: z.string(),
	}),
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
	if (submission.requestId !== (data.repair ? `repair:${data.cause.id}` : data.cause.id)) {
		throw new Error("Wrong question");
	}
	return data;
}

const receipt = z.strictObject({
	state: z.enum(["missing", "pending", "confirmed", "unconfirmed", "stopped"]),
	nativeId: z.string().optional(),
});

function replyName({ offers: available }: z.infer<typeof offers>) {
	const replies = available.filter((offer) => offer.operation === "REPLY");
	return replies.length === 1 ? replies[0]?.name : undefined;
}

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
	const action = replyName(await java.call("offers", {}, offers));
	if (action !== undefined) {
		return { content: readText(result), action };
	}
}

async function reply(
	java: Java,
	{ cause, message, thread, seen }: Question,
	name: string,
	text: string,
	repair: boolean,
	signal: AbortSignal,
) {
	const key = `reply:${cause.id}`;
	// Pi committed the answer. After a lost acknowledgment the outbox may already own it.
	const status = await java.call("receipt", { key }, receipt);
	if (signal.aborted || status.state !== "missing") {
		return;
	}
	const result = await java.together("say", repair ? `repair:${cause.id}` : key, {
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
	if (!result.ok) {
		return result.why === undefined ? result.reason : `${result.reason}. ${result.why}`;
	}
}
type Outcome = "admitted" | "refused" | "unanswered";
type Phase =
	| { phase: "submit"; refusal?: string }
	| { phase: "confirm"; outcome: Outcome }
	| { phase: "settle"; action: string; signal: "end" | "repair" }
	| { phase: "reply"; action: string; answer: EntryId; repair: boolean };
export function questions(java: Java, conversations: Conversations) {
	async function decided(id: string, turn: string) {
		try {
			await java.call("decided", { id, turn }, z.strictObject({ recorded: z.boolean() }), id);
		} catch (error) {
			// A withdrawn delivery has no row to update.
			if (!(error instanceof RefusedError)) {
				throw error;
			}
		}
	}
	const confirm = defineTask<Question, Phase, Outcome>({
		name: "session.question",
		version: 1,
		initial: ({ stopped }) =>
			stopped === true ? { phase: "confirm", outcome: "unanswered" } : { phase: "submit" },
		phases: {
			async submit(task, runtime, ctx) {
				const room = await runtime.conversation(runtime.conversationId, ctx);
				if (!room) {
					throw new Error("Missing conversation");
				}
				const { cause, message, thread, version } = task.input;
				const { refusal } = task.state.checkpoint;
				const repair = refusal !== undefined;
				const signal = repair ? "repair" : "end";
				let opened: Awaited<ReturnType<typeof question>>;
				try {
					opened = await conversations.questionRead(
						task.input.turn,
						async () => question(java, task.input),
						(value) => (value ? [task.input.item] : []),
					);
				} catch (error) {
					if (!(error instanceof RefusedError || error instanceof z.ZodError)) {
						return runtime.sleepUntil(runtime.now() + 1000, task.state.checkpoint, ctx);
					}
				}
				if (opened === undefined) {
					return runtime.commit(
						() => ({
							status: "running",
							checkpoint: { phase: "confirm", outcome: repair ? "refused" : "unanswered" },
						}),
						ctx,
					);
				}
				await runtime.commit(async (tx) => {
					await room.admit(tx, {
						type: "input",
						requestId: repair ? `repair:${cause.id}` : cause.id,
						content: `Work version ${JSON.stringify(version)}\n${opened.content}${repair ? `\nYour answer was refused. Nothing was sent. The reason was ${JSON.stringify(refusal)}. Answer this question once more with that correction or call end.` : ""}`,
						entry: {
							kind: "session.question",
							data: {
								turn: task.input.turn,
								cause: { ...cause },
								message,
								thread,
								version,
								action: opened.action,
								repair,
							},
						},
						whenBusy: "followUp",
						notify: { taskId: task.id, key: signal },
					});
					return {
						status: "sleeping",
						signals: [SubmissionSettled.key(signal)],
						checkpoint: { phase: "settle", signal, action: opened.action },
					};
				}, ctx);
			},
			async settle(task, runtime, ctx) {
				const { signal: key, action } = task.state.checkpoint;
				const signal = await runtime.readSignal(SubmissionSettled, key, ctx);
				if (signal?.kind !== "value") {
					throw new Error("Missing settlement");
				}
				const end = signal.value;
				await runtime.commit(
					() => ({
						status: "running",
						checkpoint:
							end.type === "input" && end.status === "done"
								? { phase: "reply", answer: end.answer, action, repair: key === "repair" }
								: { phase: "confirm", outcome: key === "repair" ? "refused" : "unanswered" },
					}),
					ctx,
				);
			},
			async reply(task, runtime, ctx) {
				const { repair, action } = task.state.checkpoint;
				const entry = await runtime.entry(task.state.checkpoint.answer, ctx);
				const answer = entry?.model?.find((m) => m.role === "assistant");
				if (answer?.stopReason === "stop") {
					const text = answer.content
						.filter((block) => block.type === "text")
						.map((block) => block.text)
						.join("")
						.trim();
					if (text) {
						let refusal: string | undefined;
						try {
							refusal = await reply(java, task.input, action, text, repair, runtime.signal);
						} catch (error) {
							if (!(error instanceof RefusedError)) {
								return runtime.sleepUntil(runtime.now() + 1000, task.state.checkpoint, ctx);
							}
							refusal = error.reason;
						}
						let checkpoint: Phase;
						if (refusal === undefined) {
							checkpoint = { phase: "confirm", outcome: "admitted" };
						} else if (repair) {
							checkpoint = { phase: "confirm", outcome: "refused" };
						} else {
							checkpoint = { phase: "submit", refusal };
						}
						return runtime.commit(() => ({ status: "running", checkpoint }), ctx);
					}
				}
				await runtime.commit(
					() => ({
						status: "running",
						checkpoint: { phase: "confirm", outcome: repair ? "refused" : "unanswered" },
					}),
					ctx,
				);
			},
			async confirm(task, runtime, ctx) {
				try {
					await decided(task.input.cause.id, task.input.turn);
				} catch {
					return runtime.sleepUntil(runtime.now() + 1000, task.state.checkpoint, ctx);
				}
				await runtime.commit(
					() => ({
						status: "terminal",
						outcome: { status: "completed", result: task.state.checkpoint.outcome },
					}),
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
	// Pi can skip a failed hook. Only a request checked against current offers can leave the session.
	const checked = new WeakMap<object, string>();
	const extension = defineExtension({
		name: "questions",
		tasks: [confirm],
		hooks: [
			hook(ToolTask, {
				async beforeTool(call, api, ctx) {
					if (call.name !== "end" && (await answered(api, ctx)) >= questionRequests) {
						return { block: "No further reads are available." };
					}
				},
				async afterTool(_call, result, api, ctx) {
					if (result.isError === true && (await answered(api, ctx)) >= questionRequests) {
						return { ...result, control: { ...result.control, terminate: true } };
					}
				},
			}),
			hook(GenerationTask, {
				async beforeProviderRequest({ model, payload }, api, ctx) {
					if (model.api !== "openai-completions") {
						return;
					}
					const live = await api.snapshot(LiveDoc, api.conversationId, ctx);
					const first = live?.run?.first;
					const repair =
						first !== undefined && questionEntry.parse(await api.entry(first, ctx)).data.repair;
					if (!repair && (await answered(api, ctx)) < questionRequests - 1) {
						return;
					}
					// A read on the last request leaves no opportunity to answer the person.
					const body = payloadWithTools.parse(payload);
					const last = {
						role: "user",
						content:
							"Final request. Answer now with the evidence you have. If a source was unavailable, explain what you could not verify. Call end only if no reply is appropriate.",
					};
					return {
						payload: {
							...body,
							messages: [...body.messages, last],
							tools: body.tools.filter((tool) => tool.function.name === "end"),
						},
					};
				},
				async beforeRequest({ messages }, api, ctx) {
					const live = await api.snapshot(LiveDoc, api.conversationId, ctx);
					const first = live?.run?.first;
					if (first === undefined) {
						return;
					}
					const { data } = questionEntry.parse(await api.entry(first, ctx));
					const currentOffers = await java.call("offers", {}, offers);
					const last = messages.at(-1);
					if (last === undefined || replyName(currentOffers) !== data.action) {
						return;
					}
					// The same comment may be offered for editing and removal. Show it once,
					// only in its thread, without keeping a second copy in Pi's history.
					const earlier = new Map<string, { at: string; text: string }>();
					for (const { own } of currentOffers.offers) {
						for (const { key, thread, at, text } of own) {
							if (thread === data.thread && text !== undefined) {
								earlier.set(key, { at, text });
							}
						}
					}
					const { item, preferences } = await java.together("look", `now:${data.turn}`, {
						session: java.address,
						matter: { kind: "item", id: parts(java.address).subject },
					});
					const findings =
						item?.revision === data.version
							? item.problems.flatMap(({ personal, revision, state, finding }) =>
									personal !== true && revision === data.version && state === "open" && finding
										? [finding]
										: [],
								)
							: [];
					checked.set(last, data.turn);
					const content = [
						...(earlier.size === 0 && findings.length === 0
							? []
							: [JSON.stringify({ earlierFeedback: [...earlier.values()], findings })]),
						...preferencesText(preferences),
					];
					if (content.length === 0) {
						return;
					}
					const current = messages.findLastIndex((message) => message.role === "user");
					const feedback = {
						role: "user" as const,
						content: content.join("\n\n"),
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
					if (
						run?.first === undefined ||
						run.turns >= questionRequests - 1 ||
						questionEntry.parse(await api.entry(run.first, ctx)).data.repair
					) {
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
				return conversations.questionRead(
					`${active.turn}:${api.callId}`,
					async () => readWork(java, active, op, input, api),
					(result) => shownItems(input, result),
				);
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
	const root = async (session: Harness) =>
		session.root(cx, {
			agent: {
				model: { provider: "gw", modelId: "question" },
				instructions,
				extensions: [extension],
				maxTurns: questionRequests,
			},
		});
	return {
		root,
		extension,
		checked,
		settings: { followUpMode: "one-at-a-time", afterFailedRun: "continue" } as const,
		async removal(session: Harness) {
			const stored = await session.snapshot(admissions, cx);
			const { tasks } = await session.inspect(cx);
			const pending = tasks
				.filter(({ record }) => record.kind === "session.question")
				.map(({ record }) => z.object({ cause: source, turn: z.uuid() }).parse(record.input));
			return {
				receipts: stored?.requests ?? {},
				async confirm() {
					for (const { cause, turn } of pending) {
						await decided(cause.id, turn);
					}
				},
			};
		},
		async admit(session: Harness, event: Envelope, index: string, digest: string) {
			const { body, cause, to } = event;
			if (
				body.kind !== "wake" ||
				(body.effect !== "CLARIFY" && (body.effect !== "TURN" || body.message === undefined))
			) {
				// A question's key cannot authorize another input, including a deletion.
				const state = await session.snapshot(admissions, cx);
				return state?.requests[index] ? "conflict" : undefined;
			}
			if (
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
			const room = await root(session);
			return room.commit(async (tx) => {
				const state = await tx.doc(admissions);
				const previous = state.requests[index];
				if (previous) {
					return previous.digest === digest ? previous.position : "conflict";
				}
				const id = await tx.createTask(confirm, input, {
					ownership: { kind: "conversation" },
					background: true,
				});
				state.requests[index] = { position: id, digest };
				return id;
			}, cx);
		},
	};
}
