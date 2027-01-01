import {
	defineDoc,
	defineTask,
	SubmissionSettled,
	type Conversation,
	type TaskId,
	type EntryId,
} from "@earendil-works/pi-durable";
import { z } from "zod";
import { sha } from "#src/transport.ts";
import { cx } from "./index.ts";
import { parts, recorded, type Java } from "./java.ts";
import { RefusedError } from "./refused.ts";

interface Question {
	id: string;
	cause: string;
	message: string;
	thread: string;
	version: string;
	seen: number;
	content: string;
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
const receipt = z.strictObject({
	state: z.enum(["missing", "pending", "confirmed", "unconfirmed", "stopped"]),
	nativeId: z.string().optional(),
});

async function reply(java: Java, { id, message, thread, seen }: Question, text: string) {
	const key = `reply:${id}`;
	// Pi committed the answer. After a lost acknowledgment the outbox may already own it.
	const status = await java.call("receipt", { key }, receipt);
	if (status.state !== "missing") {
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
		action: { name: "reply", input: { text, message, thread } },
	});
}
type Phase = { phase: "submit" | "settle" | "confirm" } | { phase: "reply"; answer: EntryId };
export function questions(java: Java) {
	const confirm = defineTask<Question, Phase, null>({
		name: "session.question",
		version: 1,
		initial: () => ({ phase: "submit" }),
		phases: {
			async submit(task, runtime, ctx) {
				const room = await runtime.conversation(runtime.conversationId, ctx);
				if (!room) {
					throw new Error("Missing conversation");
				}
				const { id, content, cause, message, thread, version } = task.input;
				await runtime.commit(async (tx) => {
					await room.admit(tx, {
						type: "input",
						requestId: id,
						content,
						entry: { kind: "session.question", data: { id, cause, message, thread, version } },
						whenBusy: "followUp",
						notify: { taskId: task.id, key: "end" },
					});
					return {
						status: "sleeping",
						signals: [SubmissionSettled.key("end")],
						checkpoint: { phase: "settle" },
					};
				}, ctx);
			},
			async settle(_, runtime, ctx) {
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
								? { phase: "reply", answer: end.answer }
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
							await reply(java, task.input, text);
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
				const { id } = task.input;
				try {
					await java.call("decided", { id }, recorded, id);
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
		abort: async (_, runtime, ctx) =>
			runtime.commit(() => ({ status: "terminal", outcome: { status: "aborted" } }), ctx),
	});
	return {
		confirm,
		async admit(room: Conversation, input: Question) {
			const digest = await sha(JSON.stringify(input));
			return room.commit(async (tx) => {
				const state = await tx.doc(admissions, room.id);
				const old = state.requests[input.id];
				if (old) {
					return old.digest === digest ? old.id : "conflict";
				}
				const id = await tx.createTask(confirm, input, {
					ownership: { kind: "conversation" },
					background: true,
				});
				state.requests[input.id] = { id, digest };
				return id;
			}, cx);
		},
	};
}
