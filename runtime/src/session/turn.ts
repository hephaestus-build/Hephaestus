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
	running: Record<string, { task: TaskId; input?: SubmissionId; room: ConversationId }>;
}>({
	kind: "session.turns",
	version: 1,
	scope: "session",
	initial: () => ({ running: {} }),
	checkpointWhen: () => false,
});
const inputEntry = z.object({ kind: z.literal("session.input"), data: z.int() });
export function activeTurn(input: unknown) {
	return inputEntry.parse(input).data;
}

interface Phase {
	phase: "submit" | "settle";
}
const done = (state: Awaited<ReturnType<typeof initialState>>, position: number) => {
	Reflect.deleteProperty(state.running, String(position));
	return { status: "terminal", outcome: { status: "completed", result: null } } as const;
};
const initialState = async (tx: Tx) => tx.doc(turns);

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
				return runtime.commit(async (tx) => done(await tx.doc(turns), position), ctx);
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

export async function submitted(harness: Harness) {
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
