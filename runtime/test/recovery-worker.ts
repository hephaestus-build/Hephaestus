import { createModels } from "@earendil-works/pi-ai/models";
import {
	fauxProvider,
	fauxAssistantMessage as answer,
	fauxToolCall,
	type FauxResponseFactory,
} from "@earendil-works/pi-ai/providers/faux";
import { createRegistry, defineExtension, type Harness } from "@earendil-works/pi-durable";
import { DurableObject } from "cloudflare:workers";
import { z } from "zod";
import { cx, openSession } from "#src/session/index.ts";
import { Java } from "#src/session/java.ts";
import { instructions, questions } from "#src/session/question.ts";
import { workTools } from "#src/session/reads.ts";
import { envelope } from "#src/session/wire.ts";
import type { Env as Runtime } from "#src/transport.ts";
import type { Receiver } from "./receiver.ts";

interface Env extends Runtime {
	ROOM: DurableObjectNamespace<Room>;
	RECEIVER: DurableObjectNamespace<Receiver>;
}
async function record(env: Env, kind: string, key: string, details: unknown) {
	if (await env.RECEIVER.getByName("test").record(kind, key, JSON.stringify(details))) {
		await scheduler.wait(30_000);
	}
}
export class Room extends DurableObject<Env> {
	private session!: Harness;
	private readonly question = questions(new Java(this.env, "17", "shared:42"));
	constructor(state: DurableObjectState, env: Env) {
		super(state, env);
		void state.blockConcurrencyWhile(async () => {
			await this.arm();
			const provider = fauxProvider();
			const models = createModels();
			models.setProvider(provider.provider);
			const result = answer("CI passed.");
			const respond: FauxResponseFactory = (context) => {
				const latest = context.messages.findLast((m) => m.role === "user");
				const content = JSON.stringify(latest);
				if (!content.includes("Did CI pass?")) {
					// Both questions refer to the answer from before the restart. Each has a different reply.
					const previous = context.messages.some(
						(m) => m.role === "assistant" && JSON.stringify(m).includes("CI passed."),
					);
					if (previous && content.includes("Which check passed?")) {
						return answer("CI.");
					}
					if (previous && content.includes("Did that check fail?")) {
						return answer("No.");
					}
					throw new Error("Missing addressed question or previous answer");
				}
				return context.messages.some((m) => m.role === "toolResult")
					? result
					: answer(fauxToolCall("open", { item: "item:42", part: "checks" }), {
							stopReason: "toolUse",
						});
			};
			provider.setResponses([respond, respond, respond, respond]);
			const registry = createRegistry();
			registry.install(
				defineExtension({
					name: "recovery",
					tools: workTools(async (op, input, api) => {
						const key = await api.memo("key", crypto.randomUUID(), cx);
						await record(env, op, key, { input, task: api.taskId });
						return {
							state: "opened",
							item: "item:42",
							part: "checks",
							kind: "change",
							common: "change",
							instructions: "",
							filterHelp: "",
							parts: {},
							relations: {},
							version: "v1",
							evidence: "check",
							content: [{ place: "CI", kind: "text", content: "passed" }],
						};
					}),
					tasks: [this.question.confirm],
				}),
			);
			this.session = await openSession(state.storage, {
				registry,
				models,
				settings: { followUpMode: "one-at-a-time" },
				onWake: (wake) => {
					if (wake.active || wake.at !== undefined) {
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
		const wake = this.session.wake();
		if (wake.active || wake.at !== undefined) {
			await this.arm();
		}
		this.session.resume();
	}
	async admit(content: string) {
		await this.arm();
		const room = await this.session.root(cx, {
			agent: { model: { provider: "faux", modelId: "faux-1" }, instructions },
		});
		const parsed = envelope.safeParse(JSON.parse(content));
		if (!parsed.success) {
			return "invalid";
		}
		const result = await this.question.admit(room, parsed.data);
		this.session.resume();
		return result;
	}
}
const call = z.object({
	op: z.enum(["open", "offers", "receipt", "together", "decided"]),
	key: z.string(),
	body: z.object({
		owner: z.strictObject({ kind: z.literal("session"), address: z.literal("shared:42") }),
		key: z.string().optional(),
		id: z.string().optional(),
		request: z.unknown().optional(),
		cause: z.unknown().optional(),
		turn: z.uuid().optional(),
		input: z.unknown().optional(),
		op: z.literal("say").optional(),
	}),
});
const ok = (value: object) => Response.json({ ok: true, value });
const worker = {
	async fetch(request: Request, env: Env) {
		const receiver = env.RECEIVER.getByName("test");
		if (new URL(request.url).hostname === "java") {
			const { op, key, body } = call.parse(await request.json());

			if (op === "offers") {
				const state = await receiver.inspect();
				return ok({
					offers:
						(state.blocked?.length ?? 0) > 0
							? []
							: [{ name: "reply", words: "Answer the thread.", inputs: [], own: [] }],
				});
			}
			if (op === "open") {
				await record(env, "question", key, {
					input: body.input,
					cause: body.cause,
					turn: body.turn,
				});
				const input = z
					.object({
						item: z.literal("item:42"),
						part: z.literal("discussion"),
						member: z.enum(["review:11", "review:12", "review:13"]),
						version: z.string(),
					})
					.parse(body.input);
				if (input.version === "blocked") {
					await receiver.record("blocked", key, "");
				}
				if (input.version === "withdrawn") {
					return ok({ state: "gap", reason: "refused" });
				}
				return ok({
					...input,
					state: "opened",
					kind: "change",
					common: "change",
					instructions: "",
					filterHelp: "",
					parts: {},
					relations: {},
					version: input.version === "v2" ? "v1" : input.version,
					...(input.version === "truncated" ? { gap: "incomplete", cursor: "1" } : {}),
					evidence: "comment",
					content: [
						{
							place: "comment",
							kind: "text",
							content: {
								"review:11": "Did CI pass?",
								"review:12": "Which check passed?",
								"review:13": "Did that check fail?",
							}[input.member],
						},
					],
				});
			}
			if (op === "receipt") {
				await record(env, op, key, body.key);
				const records = await receiver.inspect();
				const sent = records.reply?.some((row) => row.key === body.key);
				return ok({ state: sent === true ? "pending" : "missing" });
			}
			if (op === "decided") {
				await record(env, "done", key, body.id);
				return ok({ recorded: true });
			}
			await record(env, "reply", key, body.request);
			return ok({ ok: true });
		}
		return Response.json(
			request.method === "POST"
				? await env.ROOM.getByName("test").admit(await request.text())
				: await receiver.inspect(),
		);
	},
};
export default worker;
export { Receiver } from "./receiver.ts";
