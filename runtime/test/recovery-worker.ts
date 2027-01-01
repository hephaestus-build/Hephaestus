import type { Receiver } from "./receiver.ts";

import { createModels } from "@earendil-works/pi-ai/models";
import {
	fauxProvider,
	fauxAssistantMessage as answer,
	fauxToolCall,
} from "@earendil-works/pi-ai/providers/faux";
import {
	createRegistry,
	defineTool,
	defineTask,
	defineExtension,
	defineDoc,
	SubmissionSettled,
	type TaskId,
	type Harness,
} from "@earendil-works/pi-durable";
import { obj } from "@earendil-works/pi-schema";
import { DurableObject } from "cloudflare:workers";
import { cx, openSession } from "#src/session/index.ts";
import { sha } from "#src/transport.ts";

const admissions = defineDoc<{ requests: Record<string, { id: TaskId; digest: string }> }>({
	kind: "test.admissions",
	version: 1,
	scope: "conversation",
	history: "latest",
	fork: "initial",
	initial: () => ({ requests: {} }),
	checkpointWhen: () => false,
});

interface Env {
	ROOM: DurableObjectNamespace<Room>;
	RECEIVER: DurableObjectNamespace<Receiver>;
}
function extensions(env: Env) {
	async function record(kind: string, key: string, task: number) {
		if (await env.RECEIVER.getByName("test").record(kind, key, task)) {
			await scheduler.wait(30_000);
		}
	}
	const reply = defineTool({
		name: "reply",
		parameters: obj({}),
		description: "Reply.",
		replay: "safe",
		async execute(_, api, ctx) {
			const key = await api.memo("key", crypto.randomUUID(), ctx);
			await record("reply", key, api.taskId);
			return { output: [{ type: "text", text: "Delivered." }], control: { terminate: true } };
		},
	});
	const confirm = defineTask<{ id: string; body: string }, { phase: "submit" | "confirm" }, null>({
		name: "confirm",
		version: 1,
		initial: () => ({ phase: "submit" }),
		phases: {
			async submit(task, runtime, ctx) {
				const room = await runtime.conversation(runtime.conversationId, ctx);
				if (!room) {
					throw new Error("Missing conversation");
				}
				await runtime.commit(async (tx) => {
					await room.admit(tx, {
						type: "input",
						requestId: task.input.id,
						content: task.input.body,
						notify: { taskId: task.id, key: "end" },
					});
					return {
						status: "sleeping",
						signals: [SubmissionSettled.key("end")],
						checkpoint: { phase: "confirm" },
					};
				}, ctx);
			},
			async confirm(task, runtime, ctx) {
				const signal = await runtime.readSignal(SubmissionSettled, "end", ctx);
				if (signal?.kind !== "value") {
					throw new Error("Missing settlement");
				}
				await record(signal.value.status, task.input.id, task.id);
				await runtime.commit(
					() => ({ status: "terminal", outcome: { status: "completed", result: null } }),
					ctx,
				);
			},
		},
		abort: async (_, runtime, ctx) =>
			runtime.commit(() => ({ status: "terminal", outcome: { status: "aborted" } }), ctx),
	});
	return { reply, confirm };
}
export class Room extends DurableObject<Env> {
	private session!: Harness;
	private readonly tools = extensions(this.env);
	constructor(state: DurableObjectState, env: Env) {
		super(state, env);
		void state.blockConcurrencyWhile(async () => {
			await this.arm();
			const provider = fauxProvider();
			const models = createModels();
			models.setProvider(provider.provider);
			provider.setResponses([answer(fauxToolCall("reply", {}), { stopReason: "toolUse" })]);
			const registry = createRegistry();
			registry.install(
				defineExtension({
					name: "recovery",
					tools: [this.tools.reply],
					tasks: [this.tools.confirm],
				}),
			);
			this.session = await openSession(state.storage, {
				registry,
				models,
				onWake: (wake) => {
					if (wake.active) {
						void this.arm();
					}
				},
			});
		});
	}
	private async arm() {
		return this.ctx.storage.setAlarm(Date.now() + 500);
	}
	async alarm() {
		if (this.session.wake().active) {
			await this.arm();
		}
		this.session.resume();
	}
	async admit(body: string) {
		await this.arm();
		const id = "question";
		const digest = await sha(body);
		const room = await this.session.root(cx, {
			agent: { model: { provider: "faux", modelId: "faux-1" } },
		});
		const result = await room.commit(async (tx) => {
			const state = await tx.doc(admissions, room.id);
			const existing = state.requests[id];
			if (existing) {
				return existing.digest === digest ? existing.id : "conflict";
			}
			const task = await tx.createTask(
				this.tools.confirm,
				{ id, body },
				{ ownership: { kind: "conversation" }, background: true },
			);
			state.requests[id] = { id: task, digest };
			return task;
		}, cx);
		this.session.resume();
		return result;
	}
}
const worker = {
	async fetch(request: Request, env: Env) {
		return Response.json(
			request.method === "POST"
				? await env.ROOM.getByName("test").admit(await request.text())
				: await env.RECEIVER.getByName("test").inspect(),
		);
	},
};

export default worker;

export { Receiver } from "./receiver.ts";
