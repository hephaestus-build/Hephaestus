import type { Context } from "@earendil-works/chord/context";
import {
	defineDoc,
	defineExtension,
	defineTask,
	configure,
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
import { readText } from "#src/context/queries/reads.ts";
import { preferencesText } from "#src/mentoring/sessions/together/render.ts";
import { cause as source } from "#src/platform/runtime/schema.ts";
import { questionEnd, type QuestionEnd } from "#src/reviews/workflows/contract/question.ts";
import type { Envelope, PlaceNews } from "#src/reviews/workflows/contract/session.ts";
import { AwayError, waits } from "./away.ts";
import { questionTranscript, type Conversations } from "./conversations.ts";
import { cx } from "./index.ts";
import { news, offers, type Java } from "./java.ts";
import { addressed, destination, lostText, messageOf, newsText, told } from "./place.ts";
import { results, readWork, workTools } from "./reads.ts";
import { RefusedError } from "./refused.ts";
import { character, learningTool, report, shownItems } from "./tools.ts";
import { readAgain, type Unread, UnreadError, unreadShape } from "./unread.ts";

export const questionRequests = 6;
const instructions = `${character}
The open message is the question. Its version can differ from the work version. Use it and the supplied feedback directly. Do not fetch them again.
When someone asks why a Check gave feedback, explain the reason from the supplied finding alone. Attribute it to the Check.
For a comparison with a linked decision, start with two calls together. Follow the link from the declared source part and open the changed work. Then open the linked part. If the link gives an incomplete result without a target, report the gap. Do not retry the link or ask for a copy.
Every thread here is a conversation of its own. You are told what you have not heard: in this thread, where everybody sees it, and in other threads. Use it. Open a thread before you rely on words that you were not shown.
Give the answer in this thread as final text. To write in another place, call reply. One turn sends one message. Aim for three sentences. Link to the work that supports your answer. Cite a passage by its words, and a file by its path. Leave item references, other part keys and version IDs out of the answer. Omit all details of sources you could not open. Never report success without a receipt.
Use at most ${questionRequests} requests including your answer. To leave the question unanswered, call end and give the reason.`;

const sourcesGone =
	"You wrote the earlier feedback from what you could see then. If you cannot find its source now, a person deleted or changed it. Say that it is no longer there. Do not say that you made it up.";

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
	address: { partType: string; partKey: string; version: string };
	thread: string;
	version: string;
	seen: number;
	// A comment on the item itself. All of these are one conversation.
	onItem?: true;
	// How it ended, if only the server does not know that yet.
	end?: QuestionEnd;
	// Asked again after the transcripts went. The answer can be on its way already.
	again?: true;
	// How long its tool was away before the transcripts went.
	unread?: Unread | undefined;
}
// A question whose transcript goes before its answer.
export interface Waiting {
	index: string;
	digest: string;
	input: Question;
}
const asking = z.object({
	turn: z.uuid(),
	cause: source,
	item: z.string(),
	message: z.string(),
	address: z.object({ partType: z.string(), partKey: z.string(), version: z.string() }),
	thread: z.string(),
	version: z.string(),
	seen: z.number(),
	onItem: z.literal(true).optional(),
	end: questionEnd.optional(),
	again: z.literal(true).optional(),
	unread: unreadShape.optional(),
}) satisfies z.ZodType<Question>;
const admissions = defineDoc<{
	requests: Record<string, { digest: string; position: TaskId }>;
	// One plain conversation for each thread. `read` is what it has heard of the place.
	rooms: Record<string, { id: ConversationId; read?: string; threads: string[] }>;
}>({
	kind: "session.questions",
	version: 1,
	scope: "session",
	initial: () => ({ requests: {}, rooms: {} }),
	checkpointWhen: () => false,
});
const questionEntry = z.object({
	kind: z.literal("session.question"),
	data: z.object({
		turn: z.uuid(),
		cause: source,
		thread: z.string(),
		// The conversation that holds the question.
		room: z.string(),
		action: z.string(),
		repair: z.boolean(),
		version: z.string(),
		item: z.string(),
		told,
	}),
});
const threadsKept = 100;
const roomOf = ({ item, thread, onItem }: Pick<Question, "item" | "thread" | "onItem">) =>
	onItem === true ? item : `${item}/${thread}`;
// A question reads and writes as the shared session of its item, also in a place with more than one.
const itemSession = (item: string) => `shared:${item}` as const;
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

function replyOffer({ offers: available }: z.infer<typeof offers>) {
	const replies = available.filter((offer) => offer.operation === "REPLY");
	return replies.length === 1 ? replies[0] : undefined;
}

async function question(java: Java, { item, address, cause, turn }: Question, read: () => void) {
	// A comment can have a version and a key independent of the item and reply destination.
	const input = { item: `item:${item}`, ...address };
	const result = await java.call("open", { input, cause, turn }, results.open);
	if (result.state === "gap" && result.away === true) {
		throw new UnreadError("The tool gives no answer for the words of the question");
	}
	read();
	if (
		result.state !== "opened" ||
		result.item !== input.item ||
		result.partType !== input.partType ||
		result.partKey !== input.partKey ||
		result.version !== input.version ||
		result.cursor !== undefined ||
		result.gap !== undefined ||
		result.content.length === 0
	) {
		return;
	}
	const offer = replyOffer(await java.call("offers", {}, offers));
	if (offer !== undefined) {
		return {
			content: readText(result),
			action: offer.name,
			reach: offer.reach ?? [],
			words: result.content.map((part) => part.content).join("\n"),
			told: result.told,
		};
	}
}
// The place is no part of the question. An answer without it says that it is missing.
async function hear(java: Java, { thread, message }: Question, since: string | undefined) {
	try {
		return await java.call(
			"news",
			{ thread, message, ...(since === undefined ? {} : { since }) },
			news,
		);
	} catch (error) {
		if (error instanceof RefusedError) {
			return { state: "unavailable" as const };
		}
		throw error;
	}
}

async function reply(
	java: Java,
	{ cause, item, message, thread, seen }: Question,
	name: string,
	{ text, to }: NonNullable<ReturnType<typeof messageOf>>,
	repair: boolean,
	looked: readonly string[] | undefined,
	signal: AbortSignal,
) {
	const key = `reply:${cause.id}`;
	// Pi committed the answer. After a lost acknowledgment the outbox may already own it.
	const status = await java.call("receipt", { key }, receipt);
	if (signal.aborted || status.state !== "missing") {
		return;
	}
	const result = await java.together("say", repair ? `repair:${cause.id}` : key, {
		item,
		by: itemSession(item),
		key,
		kind: "tell",
		covers: [],
		dependsOn: ["revision", `thread:${thread}`],
		seen,
		text,
		looked,
		action: { name, input: { text, message, ...to } },
	});
	if (!result.ok) {
		const { reason, why } = result;
		return { reason, why: why === undefined ? reason : `${reason}. ${why}` };
	}
}
const running = z.looseObject({
	phase: z.string(),
	refused: z.unknown().optional(),
	unread: unreadShape.optional(),
	end: questionEnd.optional(),
});
const confirms = (checkpoint: unknown) => running.parse(checkpoint).end;
// Why the answer did not go out, and what the news of the question said about its place.
type Refused = Pick<z.infer<typeof told>, "fromTop" | "spoke"> & { reason: string; why: string };
// A question that was refused once ends as refused, for that reason, unless its second answer goes out.
const ended = (
	outcome: Exclude<QuestionEnd["outcome"], "refused">,
	refusal?: string,
): QuestionEnd => (refusal === undefined ? { outcome } : { outcome: "refused", reason: refusal });
type Phase =
	| { phase: "submit"; refused?: Refused; tries?: number; unread?: Unread | undefined }
	| { phase: "confirm"; end: QuestionEnd }
	| { phase: "settle"; action: string; refusal?: string }
	| { phase: "reply"; action: string; answer: EntryId; question: EntryId; refusal?: string };
type Submit = Extract<Phase, { phase: "submit" }>;
// When a question is tried again, or nothing after the whole time without its tool.
function later(
	error: unknown,
	{ refused, tries = 0, unread: failed }: Submit,
	wordsRead: boolean,
	{ id, now, limit }: { id: string; now: number; limit: number },
): { due: number; checkpoint: Submit } | undefined {
	const waiting = { phase: "submit", ...(refused === undefined ? {} : { refused }) } as const;
	if (error instanceof UnreadError) {
		const unread = readAgain(failed, now, limit);
		return unread && { due: unread.due, checkpoint: { ...waiting, unread } };
	}
	const due = error instanceof AwayError ? error.until : now + waits(tries);
	// A failure of the server says nothing about the tool, so its time does not count.
	const unread = wordsRead ? undefined : failed && { ...failed, at: due, due };
	// This can go on without an end, so an operator must see it.
	if (!(error instanceof AwayError) && waits(tries) === waits(Infinity)) {
		const name = error instanceof Error ? error.name : typeof error;
		console.error(`The question ${id} still waits after ${String(tries + 1)} failures: ${name}`);
	}
	return { due, checkpoint: { ...waiting, unread, tries: tries + 1 } };
}
// The tasks that still hold a question. One that only confirms has its answer.
const open = async (session: Harness) => {
	const { tasks } = await session.inspect(cx);
	return tasks
		.filter(({ record }) => record.kind === "session.question")
		.map(({ record }) => {
			const input = asking.parse(record.input);
			// A task that has not started has both in its input.
			const state = "checkpoint" in record.state ? running.parse(record.state.checkpoint) : input;
			return {
				id: record.id,
				room: record.conversationId,
				input,
				end: input.end ?? state.end,
				unread: state.unread,
			};
		});
};
export function questions(
	java: Java,
	conversations: Conversations,
	// Whether everything that the session was told still stands. Otherwise no question starts.
	fresh: (question: { turn: string; room: string; item: string }) => Promise<boolean>,
	wordsLimit: number,
) {
	async function decided({ cause: { id }, item, turn }: Question, end: QuestionEnd) {
		try {
			await java
				.on(item)
				.call("decided", { id, turn, ...end }, z.strictObject({ recorded: z.boolean() }), id);
		} catch (error) {
			// A withdrawn delivery has no row to update.
			if (!(error instanceof RefusedError)) {
				throw error;
			}
		}
	}
	const confirm = defineTask<Question, Phase, QuestionEnd["outcome"]>({
		name: "session.question",
		version: 1,
		initial: ({ end, unread }) =>
			end === undefined ? { phase: "submit", unread } : { phase: "confirm", end },
		phases: {
			async submit(task, runtime, ctx) {
				const room = await runtime.conversation(runtime.conversationId, ctx);
				if (!room) {
					throw new Error("Missing conversation");
				}
				const { cause, item, message, thread, version } = task.input;
				const { refused } = task.state.checkpoint;
				const own = java.on(item);
				const key = roomOf(task.input);
				const repair = refused !== undefined;
				const signal = repair ? "repair" : "end";
				const before = await runtime.snapshot(admissions, ctx);
				const since = before?.rooms[key]?.read;
				let opened: Awaited<ReturnType<typeof question>>;
				let heard: PlaceNews | undefined;
				let missing: "withdrawn" | "failed" = "withdrawn";
				const words = { read: false };
				try {
					if (task.input.again === true) {
						const sent = await own.call("receipt", { key: `reply:${cause.id}` }, receipt);
						if (sent.state !== "missing") {
							await runtime.commit(
								() => ({
									status: "running",
									checkpoint: { phase: "confirm", end: ended("answered") },
								}),
								ctx,
							);
							return;
						}
					}
					opened = await conversations.questionRead(
						task.input.turn,
						key,
						async () => {
							const found = await question(own, task.input, () => {
								words.read = true;
							});
							// A repair goes on in the conversation that has heard it.
							if (!found || repair) {
								return found;
							}
							// After the question. What was told before stays for the next one if nobody can read this one.
							if (!(await fresh({ turn: task.input.turn, room: key, item }))) {
								throw new AwayError(runtime.now() + 1000);
							}
							heard = await hear(own, task.input, since);
							return found;
						},
						(found) => {
							// Only news that nothing ended on its way may give a person a number.
							heard &&= conversations.named(heard);
							return {
								items: found ? [item, ...(heard?.state === "read" ? heard.items : [])] : [],
								told: [...(found?.told ?? []), ...(heard?.state === "read" ? heard.told : [])],
							};
						},
					);
				} catch (error) {
					if (error instanceof z.ZodError) {
						missing = "failed";
					} else if (!(error instanceof RefusedError)) {
						const next = later(error, task.state.checkpoint, words.read, {
							id: cause.id,
							now: runtime.now(),
							limit: wordsLimit,
						});
						return next === undefined
							? runtime.commit(
									() => ({
										status: "running",
										checkpoint: { phase: "confirm", end: ended("unread", refused?.reason) },
									}),
									ctx,
								)
							: runtime.sleepUntil(next.due, next.checkpoint, ctx);
					}
				}
				if (opened === undefined) {
					return runtime.commit(
						() => ({
							status: "running",
							checkpoint: { phase: "confirm", end: ended(missing, refused?.reason) },
						}),
						ctx,
					);
				}
				const lost = lostText(conversations.lost(key)).map((text) => `${text}\n\n`);
				await runtime.commit(async (tx) => {
					// Another thread can wait for its answer now. Its question is news here too.
					const { items: others } = await tx.scanTasks(
						{ kind: "session.question", order: "descending" },
						64,
					);
					const answering = others.flatMap(({ id, conversationId, input, state }) =>
						id !== task.id &&
						conversationId !== runtime.conversationId &&
						"checkpoint" in state &&
						!confirms(state.checkpoint)
							? [asking.parse(input).thread]
							: [],
					);
					const state = await tx.doc(admissions);
					const place = state.rooms[key];
					if (!place) {
						throw new Error("Missing conversation");
					}
					if (heard?.state === "read") {
						place.read = heard.read;
						const threads = new Set(heard.others.map((other) => other.thread));
						place.threads = [...place.threads.filter((one) => !threads.has(one)), ...threads].slice(
							-threadsKept,
						);
					}
					await room.admit(tx, {
						type: "input",
						requestId: repair ? `repair:${cause.id}` : cause.id,
						content: `${heard ? `${newsText(heard, since === undefined, opened.reach, answering)}\n\n` : ""}${lost.join("")}Work version ${JSON.stringify(version)}\n${opened.content}${repair ? `\nYour answer was refused. Nothing was sent. The reason was ${JSON.stringify(refused.why)}. Answer this question once more with that correction or call end.` : ""}`,
						entry: {
							kind: "session.question",
							data: {
								turn: task.input.turn,
								cause: { ...cause },
								message,
								thread,
								version,
								item,
								room: key,
								action: opened.action,
								repair,
								told: {
									words: opened.words,
									fromTop: refused?.fromTop ?? (heard?.state === "read" && heard.fromTop),
									spoke:
										refused?.spoke ??
										(heard?.state === "read" && heard.here.some(({ by }) => by === undefined)),
									reach: [...opened.reach],
									threads: [...place.threads],
								},
							},
						},
						whenBusy: "followUp",
						notify: { taskId: task.id, key: signal },
					});
					return {
						status: "sleeping",
						signals: [SubmissionSettled.key(signal)],
						checkpoint: {
							phase: "settle",
							action: opened.action,
							...(refused === undefined ? {} : { refusal: refused.reason }),
						},
					};
				}, ctx);
			},
			async settle(task, runtime, ctx) {
				const { refusal, action } = task.state.checkpoint;
				const key = refusal === undefined ? "end" : "repair";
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
								? {
										phase: "reply",
										answer: end.answer,
										question: end.entry,
										action,
										...(refusal === undefined ? {} : { refusal }),
									}
								: { phase: "confirm", end: ended("failed", refusal) },
					}),
					ctx,
				);
			},
			async reply(task, runtime, ctx) {
				const { refusal: earlier, action } = task.state.checkpoint;
				const repair = earlier !== undefined;
				const entry = await runtime.entry(task.state.checkpoint.answer, ctx);
				const asked = questionEntry.parse(
					await runtime.entry(task.state.checkpoint.question, ctx),
				).data;
				const message = messageOf(
					entry?.model?.find((m) => m.role === "assistant"),
					{ ...asked.told, thread: asked.thread },
				);
				if (message) {
					let refusal: { reason: string; why: string } | undefined;
					try {
						refusal = await reply(
							java.on(task.input.item),
							task.input,
							action,
							message,
							repair,
							conversations.restsOn(questionTranscript(asked.room), task.input.item),
							runtime.signal,
						);
					} catch (error) {
						if (!(error instanceof RefusedError)) {
							return runtime.sleepUntil(runtime.now() + 1000, task.state.checkpoint, ctx);
						}
						refusal = { reason: error.reason, why: error.reason };
					}
					let checkpoint: Phase;
					if (refusal === undefined) {
						checkpoint = { phase: "confirm", end: ended("answered") };
					} else if (repair) {
						checkpoint = { phase: "confirm", end: { outcome: "refused", reason: refusal.reason } };
					} else {
						const { fromTop, spoke } = asked.told;
						checkpoint = { phase: "submit", refused: { ...refusal, fromTop, spoke } };
					}
					return runtime.commit(() => ({ status: "running", checkpoint }), ctx);
				}
				await runtime.commit(
					() => ({
						status: "running",
						checkpoint: { phase: "confirm", end: ended("silent", earlier) },
					}),
					ctx,
				);
			},
			async confirm(task, runtime, ctx) {
				try {
					await decided(task.input, task.state.checkpoint.end);
				} catch {
					return runtime.sleepUntil(runtime.now() + 1000, task.state.checkpoint, ctx);
				}
				await runtime.commit(
					() => ({
						status: "terminal",
						outcome: { status: "completed", result: task.state.checkpoint.end.outcome },
					}),
					ctx,
				);
			},
		},
		abort: async (task, runtime, ctx) =>
			runtime.commit(async (tx) => {
				// Stop the answer, but still clear the acknowledgment if Java is down.
				const end = confirms(task.state.checkpoint) ?? ended("stopped");
				await tx.createTask(
					confirm,
					{ ...task.input, end },
					{
						ownership: { kind: "conversation" },
						background: true,
					},
				);
				return { status: "terminal", outcome: { status: "aborted" } };
			}, ctx),
	});
	// Pi can skip a failed hook. Only a request checked against current offers can leave the session.
	const checked = new WeakMap<object, { room: ConversationId; turn: string }>();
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
							tools: body.tools.filter((tool) => ["end", "reply"].includes(tool.function.name)),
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
					const own = java.on(data.item);
					const currentOffers = await own.call("offers", {}, offers);
					const last = messages.at(-1);
					if (last === undefined || replyOffer(currentOffers)?.name !== data.action) {
						return;
					}
					// The same comment may be offered for editing and removal. Show it once,
					// only in its thread, without keeping a second copy in Pi's history.
					const earlier = new Map<string, { at: string; text: string }>();
					for (const offer of currentOffers.offers) {
						for (const { key, thread, at, text } of offer.own) {
							if (thread === data.thread && text !== undefined) {
								earlier.set(key, { at, text });
							}
						}
					}
					const { item, preferences } = await own.together("look", `now:${data.turn}`, {
						session: itemSession(data.item),
						matter: { kind: "item", id: data.item },
					});
					const findings =
						item?.revision === data.version
							? item.problems.flatMap(({ personal, revision, state, finding }) =>
									personal !== true && revision === data.version && state === "open" && finding
										? [finding]
										: [],
								)
							: [];
					checked.set(last, { room: api.conversationId, turn: data.turn });
					const content = [
						...(earlier.size === 0 && findings.length === 0
							? []
							: [JSON.stringify({ earlierFeedback: [...earlier.values()], findings })]),
						// In the instructions, far from these words, the model followed such a line less often.
						...(earlier.size > 0 || data.told.spoke ? [sourcesGone] : []),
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
			learningTool(async (api) => {
				const { item } = await api.commit(async (tx) => activeQuestion(tx, api.conversationId), cx);
				return java.on(item);
			}),
			...workTools(async (op, input, api) => {
				const active = await api.commit(async (tx) => activeQuestion(tx, api.conversationId), cx);
				return conversations.questionRead(
					`${active.turn}:${api.callId}`,
					active.room,
					async () => readWork(java.on(active.item), active, op, input, api),
					(result) => ({
						items: shownItems(input, result),
						told: result.state === "opened" ? result.told : undefined,
					}),
				);
			}),
			defineTool({
				name: "reply",
				description:
					"Write your one message of this turn in the place that you name, and end the turn. An answer in the thread of the question needs no call.",
				parameters: destination,
				replay: "safe",
				execute: async (input, api) => {
					const active = await api.commit(async (tx) => activeQuestion(tx, api.conversationId), cx);
					const message = addressed(input, { ...active.told, thread: active.thread });
					return typeof message === "string"
						? { ...report(message), isError: true }
						: report("The turn ended.", true);
				},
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
	const agent = {
		model: { provider: "gw", modelId: "question" },
		instructions,
		extensions: [extension],
		maxTurns: questionRequests,
	};
	// The receipt, the conversation of the thread and the task of the question come in one commit.
	const enter = async (session: Harness, { index, digest, input }: Waiting) =>
		session.commit(async (tx) => {
			const state = await tx.doc(admissions);
			const previous = state.requests[index];
			if (previous) {
				return previous.digest === digest ? previous.position : "conflict";
			}
			const key = roomOf(input);
			let room = state.rooms[key]?.id;
			if (room === undefined) {
				({ id: room } = await tx.createConversation({ ownership: { kind: "ownerless" } }));
				await configure(tx, room, agent);
				state.rooms[key] = { id: room, threads: [] };
			}
			const id = await tx.createTask(confirm, input, {
				ownership: { kind: "conversation" },
				conversationId: room,
				background: true,
			});
			state.requests[index] = { position: id, digest };
			return id;
		}, cx);
	return {
		extension,
		checked,
		settings: { followUpMode: "one-at-a-time", afterFailedRun: "continue" } as const,
		async removal(session: Harness) {
			const stored = await session.snapshot(admissions, cx);
			const receipts = { ...stored?.requests };
			const waiting: Waiting[] = [];
			const decidedOnly: { input: Question; end: QuestionEnd }[] = [];
			for (const { id, input, end, unread } of await open(session)) {
				const index = Object.keys(receipts).find((key) => receipts[key]?.position === id);
				const admitted = index === undefined ? undefined : receipts[index];
				if (end !== undefined) {
					decidedOnly.push({ input, end });
				} else if (index === undefined || !admitted) {
					// Both come in one commit. Closing now would lose a question that nobody answered.
					throw new Error("A question has no receipt");
				} else {
					Reflect.deleteProperty(receipts, index);
					waiting.push({
						index,
						digest: admitted.digest,
						input: { ...input, again: true, unread },
					});
				}
			}
			return {
				receipts,
				waiting,
				async confirm() {
					for (const { input, end } of decidedOnly) {
						await decided(input, end);
					}
				},
			};
		},
		enter,
		// A question that a transcript holds. One that waits to start holds nothing, and a confirmation needs no words.
		async answering(session: Harness) {
			const { tasks } = await session.inspect(cx);
			return tasks.some(({ record }) => {
				if (record.kind !== "session.question" || !("checkpoint" in record.state)) {
					return false;
				}
				const { phase, refused } = running.parse(record.state.checkpoint);
				return (
					phase === "settle" || phase === "reply" || (phase === "submit" && refused !== undefined)
				);
			});
		},
		async working(session: Harness) {
			const waiting = await open(session);
			return waiting.length > 0;
		},
		// Ends the answers that are being written. Each still clears its acknowledgment.
		async stop(session: Harness) {
			const waiting = await open(session);
			for (const id of new Set(waiting.map(({ room }) => room))) {
				const room = await session.conversation(id, cx);
				await room?.abort(cx, { background: true });
			}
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
				body.message === undefined ||
				body.messagePartType === undefined ||
				body.messagePartKey === undefined ||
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
				partType: body.messagePartType,
				partKey: body.messagePartKey,
				version: body.messageVersion,
			};
			const input: Question = {
				turn: crypto.randomUUID(),
				cause,
				item,
				message,
				address,
				thread,
				version,
				seen,
				...(body.onItem === true ? { onItem: true } : {}),
			};
			return enter(session, { index, digest, input });
		},
	};
}
