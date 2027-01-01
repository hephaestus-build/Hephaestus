import {
	createRegistry,
	defineExtension,
	defineTool,
	type Harness,
} from "@earendil-works/pi-durable";
import { obj } from "@earendil-works/pi-schema";
import { DurableObject } from "cloudflare:workers";
import { z } from "zod";
import { metered } from "#src/session-model.ts";
import { cx, openSession, sessionModels } from "#src/session/index.ts";
import { Java } from "#src/session/java.ts";
import { activeQuestion, questions } from "#src/session/question.ts";
import { envelope } from "#src/session/wire.ts";
import { sha, type Env as Runtime } from "#src/transport.ts";
import { modelStream } from "./model-stream.ts";
import type { png } from "./png.ts";
import type { Receiver } from "./receiver.ts";

interface Env extends Runtime {
	IMAGE: typeof png;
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
	private readonly java = new Java(this.env, "17", "shared:42");
	private readonly question = questions(this.java);
	constructor(state: DurableObjectState, env: Env) {
		super(state, env);
		void state.blockConcurrencyWhile(async () => {
			await this.arm();
			const models = sessionModels("question", async (request, key) => {
				const root = await this.session.root(cx);
				const { cause, turn } = await root.commit(async (tx) => activeQuestion(tx, root.id), cx);
				return metered(env, state.storage, this.java.binding, key, cause, turn)(request);
			});
			const registry = createRegistry();
			registry.install(this.question.extension);
			registry.install(
				defineExtension({
					name: "other",
					tools: [
						defineTool({
							name: "reply",
							description: "Reply in a separate conversation.",
							parameters: obj({}),
							replay: "safe",
							execute: async () => {
								throw new Error("Unexpected reply tool");
							},
						}),
					],
				}),
			);
			this.session = await openSession(state.storage, {
				registry,
				models,
				settings: this.question.settings,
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
	async waitForQueue() {
		for (let i = 0; i < 250; i += 1) {
			const { submissions } = await this.session.inspect(cx);
			if (submissions.some((entry) => entry.status === "queued")) {
				return true;
			}
			await scheduler.wait(20);
		}
		return false;
	}
	async stop() {
		const room = await this.session.root(cx);
		await room.abort(cx, { background: true });
		return true;
	}
	async admit(content: string) {
		await this.arm();
		const parsed = envelope.safeParse(JSON.parse(content));
		if (!parsed.success) {
			return "invalid";
		}
		const result = await this.question.admit(this.session, parsed.data);
		this.session.resume();
		return result;
	}
}
const call = z.object({
	op: z.enum(["reserve", "dispatch", "settle", "open", "offers", "receipt", "together", "decided"]),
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
function checkFeedback(raw: string, content: string) {
	let thread = "9";
	if (content.includes("Which check passed?")) {
		thread = "10";
	} else if (content.includes("Did that check fail?")) {
		thread = "11";
	}
	if (
		!raw.includes(`Earlier on thread ${thread}.`) ||
		raw.match(/Earlier on thread/gu)?.length !== 1 ||
		raw.includes("internal-key")
	) {
		throw new Error("Missing or unrelated feedback in the question");
	}
}
function answer(raw: string, image: typeof png) {
	const { messages, tools } = z
		.object({
			messages: z.array(z.object({ role: z.string(), content: z.unknown() })),
			tools: z.array(z.object({ function: z.object({ name: z.string() }) })),
		})
		.parse(JSON.parse(raw));
	if (
		tools
			.map((tool) => tool.function.name)
			.toSorted()
			.join(",") !== "end,find,follow,open,practices,search"
	) {
		throw new Error("Wrong tools for an addressed question");
	}
	if (raw.includes(image.data)) {
		if (messages.at(-2)?.role !== "tool" || messages.at(-1)?.role !== "user") {
			throw new Error("Image split a tool call from its result");
		}
		return { words: "Image checked." };
	}
	const latest = messages.findLast((m) => m.role === "user");
	const content = JSON.stringify(latest);
	checkFeedback(raw, content);
	if (content.includes("Try until done.")) {
		return { words: " " };
	}
	if (content.includes("Your answer was empty.") && raw.includes("Try until done.")) {
		return { name: "open", arguments: { item: "item:42", part: "checks" } };
	}
	if (content.includes("Why is this empty?") || content.includes("Your answer was empty.")) {
		return { words: " " };
	}
	if (content.includes("Stop before sending.")) {
		return { words: "Do not send." };
	}
	if (content.includes("Check the image.")) {
		return { name: "open", arguments: { item: "item:42", part: "image" } };
	}
	if (content.includes("No answer needed.")) {
		return { name: "end", arguments: { reason: "They asked for silence." } };
	}
	if (messages.at(-1)?.role !== "tool") {
		return { name: "open", arguments: { item: "item:42", part: "checks" } };
	}
	return answerFromChecks(content, messages);
}
function answerFromChecks(content: string, messages: { role: string }[]) {
	if (content.includes("Did CI pass?")) {
		return { words: "CI passed." };
	}
	const previous = messages.some(
		(m) => m.role === "assistant" && JSON.stringify(m).includes("CI passed."),
	);
	if (previous && content.includes("Which check passed?")) {
		return { words: "CI." };
	}
	if (previous && content.includes("Did that check fail?")) {
		return { words: "No." };
	}
	throw new Error("Missing addressed question or previous answer");
}
async function open(env: Env, key: string, body: z.infer<typeof call>["body"]) {
	const receiver = env.RECEIVER.getByName("test");

	const part = z.object({ part: z.enum(["checks", "image"]) }).safeParse(body.input);
	if (part.success) {
		await record(env, "open", key, { input: body.input, turn: body.turn, cause: body.cause });
		return ok({
			state: "opened",
			item: "item:42",
			part: part.data.part,
			...(part.data.part === "image" ? { image: env.IMAGE } : {}),
			kind: "change",
			common: "change",
			instructions: "",
			filterHelp: "",
			parts: {},
			relations: {},
			version: "v1",
			evidence: "check",
			content: [{ place: "CI", kind: "text", content: "passed" }],
		});
	}
	await record(env, "question", key, {
		input: body.input,
		cause: body.cause,
		turn: body.turn,
	});
	const input = z
		.object({
			item: z.literal("item:42"),
			part: z.enum(["discussion", "messages", "comments"]),
			member: z.enum(["review:11", "1712345678.012345", "11"]),
			version: z.string(),
		})
		.parse(body.input);
	if (input.version === "stopping") {
		await receiver.record("stopping", z.object({ id: z.uuid() }).parse(body.cause).id, "");
		await scheduler.wait(1000);
	}
	if (input.version === "stop-send") {
		await receiver.record("cancelReply", z.object({ id: z.uuid() }).parse(body.cause).id, "");
	}
	if (input.version === "budget") {
		await receiver.record("denied", z.object({ id: z.uuid() }).parse(body.cause).id, "");
	}
	if (["ambiguous", "blocked", "misnamed"].includes(input.version)) {
		await receiver.record("permission", key, input.version);
	}
	if (input.version === "withdrawn") {
		return ok({ state: "gap", reason: "refused" });
	}
	const versions: Record<string, string> = {
		"stop-send": "Stop before sending.",
		image: "Check the image.",
		empty: "Why is this empty?",
		repeated: "Try until done.",
		silent: "No answer needed.",
	};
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
				content:
					versions[input.version] ??
					{
						"review:11": "Did CI pass?",
						"1712345678.012345": "Which check passed?",
						"11": "Did that check fail?",
					}[input.member],
			},
		],
	});
}
async function payment(env: Env, { op, key, body }: z.infer<typeof call>) {
	const receiver = env.RECEIVER.getByName("test");
	const { id } = z.object({ id: z.uuid() }).parse(body.cause);
	await receiver.record(op, key, id);
	if (op === "reserve") {
		const state = await receiver.inspect();
		if (state.denied?.some((r) => r.key === id) === true) {
			if (await env.ROOM.getByName("test").waitForQueue()) {
				await receiver.record("queued", key, id);
			}
			return Response.json({ ok: false, reason: "budget" });
		}
		return ok({
			state: "granted",
			lease: "1",
			expires: "2030-01-01T00:00:00Z",
			binding: { id: "instance:17", digest: await sha("test") },
			maxOutput: 2048,
		});
	}
	return op === "dispatch" ? ok({ state: "send" }) : ok({ recorded: true });
}
async function receipt(env: Env, key: string, reply: string | undefined) {
	const receiver = env.RECEIVER.getByName("test");
	await record(env, "receipt", key, reply);
	const records = await receiver.inspect();
	if (records.cancelReply?.some((row) => reply === `reply:${row.key}`) === true) {
		await receiver.record("checking", key, "");
		await scheduler.wait(1000);
	}
	const sent = records.reply?.some((row) => row.key === reply);
	return ok({ state: sent === true ? "pending" : "missing" });
}
const worker = {
	async fetch(request: Request, env: Env) {
		const receiver = env.RECEIVER.getByName("test");
		if (new URL(request.url).hostname === "provider") {
			const raw = await request.text();
			const result = answer(raw, env.IMAGE);
			await receiver.record("provider", await sha(raw), JSON.stringify(result));
			return new Response(modelStream(raw, result), {
				headers: { "content-type": "text/event-stream" },
			});
		}
		if (new URL(request.url).hostname === "java") {
			const { op, key, body } = call.parse(await request.json());

			if (op === "reserve" || op === "dispatch" || op === "settle") {
				return payment(env, { op, key, body });
			}
			if (op === "offers") {
				const state = await receiver.inspect();
				const own = ["9", "10", "11"].map((thread) => ({
					thread,
					key: `internal-key-${thread}`,
					name: "comment",
					at: "2026-03-01T10:00:00Z",
					text: `Earlier on thread ${thread}.`,
				}));
				const answerThread = {
					name: "slack.reply",
					operation: "REPLY",
					words: "Answer the thread.",
					inputs: [],
					own,
				};
				const edit = { name: "edit", operation: "EDIT", words: "Edit a comment.", inputs: [], own };
				switch (state.permission?.at(-1)?.details ?? "") {
					case "ambiguous": {
						return ok({ offers: [answerThread, { ...answerThread, name: "other" }] });
					}
					case "misnamed": {
						return ok({ offers: [{ ...edit, name: "reply" }] });
					}
					case "blocked": {
						return ok({ offers: [] });
					}
					default: {
						return ok({ offers: [answerThread, edit] });
					}
				}
			}
			if (op === "open") {
				return open(env, key, body);
			}
			if (op === "receipt") {
				return receipt(env, key, body.key);
			}
			if (op === "decided") {
				const state = await receiver.inspect();
				if (state.stopping?.some((row) => row.key === key) === true) {
					await record(env, "stopConfirm", key, body.id);
				}
				await record(env, "done", key, { id: body.id, turn: z.uuid().parse(body.turn) });
				return ok({ recorded: true });
			}
			await record(env, "reply", key, body.request);
			return ok({ ok: true });
		}
		if (request.method === "DELETE") {
			return Response.json(await env.ROOM.getByName("test").stop());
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
