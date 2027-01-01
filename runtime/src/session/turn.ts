import {
	defineDoc,
	defineTask,
	LiveDoc,
	SubmissionSettled,
	type Conversation,
	type Harness,
	type SubmissionId,
	type TaskId,
	type Tx,
	type ConversationId,
} from "@earendil-works/pi-durable";
import { z } from "zod";
import { respond } from "#src/personal/kind.ts";
import { cx } from "./index.ts";
import { undecided, type Turn } from "./journal.ts";
import { unsaidNow, type Desk } from "./tools.ts";

const turns = defineDoc<{
	confirming?: TaskId;
	running: Record<string, { task: TaskId; input?: SubmissionId; room: ConversationId }>;
}>({
	kind: "session.turns",
	version: 1,
	scope: "session",
	initial: () => ({ running: {} }),
	checkpointWhen: () => false,
});
// After an abort, Pi continues from the first entry of the previous run.
// Only the submissions placed for this generation identify its owner.
export async function activeTurn(api: Pick<Harness, "snapshot">, inputs: readonly SubmissionId[]) {
	const running = await submitted(api);
	for (const [position, { input }] of Object.entries(running)) {
		if (input && inputs.includes(input)) {
			return Number(position);
		}
	}
}

interface Phase {
	phase: "submit" | "settle";
}
const done = (state: Awaited<ReturnType<typeof initialState>>, position: number) => {
	Reflect.deleteProperty(state.running, String(position));
	return { status: "terminal", outcome: { status: "completed", result: null } } as const;
};
const initialState = async (tx: Tx) => tx.doc(turns);

async function queued(
	tx: Tx,
	running: Awaited<ReturnType<typeof initialState>>["running"],
	roomId: ConversationId,
	desk: Desk,
) {
	for (const [position, { input, room }] of Object.entries(running)) {
		if (room !== roomId || input === undefined || !desk.journal.turn(Number(position))) {
			continue;
		}
		const submission = await tx.submission(input);
		if (submission?.status === "queued") {
			return true;
		}
	}
	return false;
}
async function finishShared(desk: Desk, turn: Turn) {
	try {
		const open = await unsaidNow(desk, turn.id, false);
		if (open.length === 0) {
			desk.storage.transactionSync(() =>
				desk.journal.finish(turn, { state: "quiet", reason: "The model ended without a reason" }),
			);
		}
		return true;
	} catch {
		return false;
	}
}
export function turnsOf(desk: Desk) {
	const { journal, java, storage } = desk;
	// These callbacks are stored with the message they change. A restarted task reads
	// the next unconfirmed callback, including changes made while Java was away.
	const confirm = defineTask<null, { phase: "send"; after?: number }, null>({
		name: "session.confirm",
		version: 1,
		initial: () => ({ phase: "send" }),
		phases: {
			async send(task, runtime, ctx) {
				const row = journal.callbacks()[0];
				if (row) {
					try {
						const result = await java.again(row.op, row.key, row.body);
						const refused = z.object({ refused: z.string() }).safeParse(result);
						if (refused.success) {
							console.error(`The server refused "${row.op}" of a session: ${refused.data.refused}`);
						}
					} catch {
						return runtime.sleepUntil(runtime.now() + 1000, task.state.checkpoint, ctx);
					}
					journal.confirmed(row);
					return runtime.commit(
						() => ({ status: "running", checkpoint: { phase: "send", after: row.n } }),
						ctx,
					);
				}
				return runtime.commit(async (tx) => {
					const state = await tx.doc(turns);
					delete state.confirming;
					return { status: "terminal", outcome: { status: "completed", result: null } };
				}, ctx);
			},
		},
		abort: async (_task, runtime, ctx) =>
			runtime.commit(async (tx) => {
				const state = await tx.doc(turns);
				delete state.confirming;
				return { status: "terminal", outcome: { status: "aborted" } };
			}, ctx),
	});
	const finish = defineTask<{ position: number; content: string }, Phase, null>({
		name: "session.turn",
		version: 1,
		initial: () => ({ phase: "submit" }),
		phases: {
			async submit(task, runtime, ctx) {
				const { position, content } = task.input;
				const room = await runtime.conversation(runtime.conversationId, ctx);
				if (!room) {
					throw new Error("Missing session conversation");
				}
				return runtime.commit(async (tx) => {
					const state = await tx.doc(turns);
					const turn = journal.turn(position);
					if (!turn || !journal.current(turn)) {
						return done(state, position);
					}
					const input = await room.admit(tx, {
						type: "input",
						entry: { kind: "session.input", data: position },
						requestId: turn.id,
						whenBusy: "followUp",
						onAbort: "keep",
						content,
						notify: { taskId: task.id, key: "end" },
					});
					state.running[String(position)] = { task: task.id, room: room.id, input };
					return {
						status: "sleeping",
						signals: [SubmissionSettled.key("end")],
						checkpoint: { phase: "settle" },
					};
				}, ctx);
			},
			async settle(task, runtime, ctx) {
				const { position } = task.input;
				const signal = await runtime.readSignal(SubmissionSettled, "end", ctx);
				if (signal?.kind !== "value") {
					throw new Error("Missing turn settlement");
				}
				const end = signal.value;
				const turn = journal.turn(position);
				if (turn && journal.current(turn) && end.type === "input") {
					if (end.status === "done") {
						const entry = await runtime.entry(end.answer, ctx);
						const message = entry?.model?.find((m) => m.role === "assistant");
						const text =
							message?.stopReason === "stop"
								? message.content
										.filter((part) => part.type === "text")
										.map((part) => part.text)
										.join("")
										.trim()
								: "";
						if (turn.asked && java.person !== undefined && text) {
							await respond(desk, turn, text);
						} else if (
							java.person === undefined &&
							journal.acted(turn) === true &&
							!(await finishShared(desk, turn))
						) {
							return runtime.sleepUntil(runtime.now() + 1000, task.state.checkpoint, ctx);
						}
					}
					storage.transactionSync(() =>
						journal.finish(turn, {
							state: "failed",
							reason: end.status === "done" ? undecided : "The turn could not finish.",
						}),
					);
				}
				// An abort leaves the other submissions queued. Start the oldest one
				// only if the aborted generation has no successor.
				const room = await runtime.conversation(runtime.conversationId, ctx);
				return runtime.commit(async (tx) => {
					const state = await tx.doc(turns);
					if (room && end.status === "unanswered") {
						const { run } = await tx.doc(LiveDoc, room.id);
						if (!run && (await queued(tx, state.running, room.id, desk))) {
							await room.admit(tx, { type: "continue" });
						}
					}
					return done(state, position);
				}, ctx);
			},
		},
		abort: async (task, runtime, ctx) =>
			runtime.commit(async (tx) => {
				const state = await tx.doc(turns);
				Reflect.deleteProperty(state.running, String(task.input.position));
				return { status: "terminal", outcome: { status: "aborted" } };
			}, ctx),
	});
	return {
		finish,
		confirm,
		async acknowledge(room: Conversation) {
			await room.commit(async (tx) => {
				const state = await tx.doc(turns);
				if (state.confirming === undefined && journal.callbacks().length > 0) {
					state.confirming = await tx.createTask(confirm, null, {
						ownership: { kind: "conversation" },
						background: true,
					});
				}
			}, cx);
		},
		async admit(room: Conversation, turn: Turn, content: string) {
			await room.commit(async (tx) => {
				const state = await tx.doc(turns);
				if (!journal.current(turn) || state.running[String(turn.position)]) {
					return;
				}
				const task = await tx.createTask(
					finish,
					{ position: turn.position, content },
					{ ownership: { kind: "conversation" }, background: true },
				);
				state.running[String(turn.position)] = { task, room: room.id };
			}, cx);
		},
	};
}

export async function submitted(harness: Pick<Harness, "snapshot">) {
	const state = await harness.snapshot(turns, cx);
	return state?.running ?? {};
}

export async function withdraw(harness: Harness, desk: Pick<Desk, "journal">) {
	const running = await submitted(harness);
	for (const [position, { room, input }] of Object.entries(running)) {
		if (input === undefined || desk.journal.turn(Number(position))) {
			continue;
		}
		if ((await harness.abortSubmission(input, cx)) !== "already_placed") {
			continue;
		}
		const conversation = await harness.conversation(room, cx);
		const generation = await conversation?.commit(async (tx) => {
			const { run } = await tx.doc(LiveDoc, room);
			return run?.inputs.includes(input) === true ? run.taskId : undefined;
		}, cx);
		if (generation !== undefined) {
			await harness.abortTask(generation, cx);
		}
	}
}
