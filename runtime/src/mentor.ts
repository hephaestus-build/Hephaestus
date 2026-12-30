import type { ConversationId, Harness, TaskId } from "@earendil-works/pi-durable";
import { DurableObject } from "cloudflare:workers";
import { z } from "zod";
import type { Instruction, Message } from "./contract/mentor.ts";
import { Journal, rejected, type Turn } from "./mentor/journal.ts";
import { Access, capabilities, instructions } from "./mentor/tools.ts";
import { restore, transfer } from "./mentor/transfer.ts";
import {
	control,
	inspect,
	notice,
	person,
	stream,
	type Entry,
	type Inspection,
} from "./mentor/wire.ts";
import { refused } from "./registry.ts";
import { metered } from "./session-model.ts";
import { conversation, cx, openSession, sessionModels } from "./session/index.ts";
import { sha, type Env } from "./transport.ts";

const occasion = z.strictObject({
	work: person,
	revision: z.string().min(1).max(1024),
	event: z.enum(["revision", "checks", "reply"]),
	at: z.iso.datetime(),
});
const workIndex = async (env: Env, workspace: string, work: string) =>
	env.MENTOR.getByName(await sha(JSON.stringify(["work", workspace, work])));
const acknowledged = (position: number) => ({ ok: true, value: { position } });
const success = <T>(value: T) => ({ ok: true, value });
function authorized(headers: Headers, workspace: string, account: string, system: boolean) {
	return (
		person.safeParse(workspace).success &&
		headers.get("x-runtime-workspace") === workspace &&
		headers.get("x-runtime-owner") === `mentor:${account}` &&
		(system || headers.get("x-runtime-principal") === `account:${account}`) &&
		headers.get("x-runtime-generation") === "1"
	);
}
async function receiveWork(
	env: Env,
	headers: Headers,
	workspace: string,
	key: string,
	raw: unknown,
) {
	const event = occasion.safeParse(raw);
	if (
		!event.success ||
		!z.uuid().safeParse(key).success ||
		!person.safeParse(workspace).success ||
		headers.get("x-runtime-owner") !== `mentor:work:${event.data.work}` ||
		headers.get("x-runtime-workspace") !== workspace ||
		headers.get("x-runtime-principal") !== "system" ||
		headers.get("x-runtime-generation") !== "1" ||
		headers.get("x-runtime-audience") !== "OPERATIONAL"
	) {
		return Response.json(refused("denied"));
	}
	try {
		const index = await workIndex(env, workspace, event.data.work);
		for (const target of await index.targets()) {
			await env.MENTOR.getByName(target).changed(workspace, key, event.data);
		}
		return Response.json(success({ recorded: true }));
	} catch {
		return new Response(null, { status: 503 });
	}
}
function matches(key: string, body: Entry["body"], account: string) {
	if (key !== body.cause.id) {
		return false;
	}
	if (body.event.kind === "result") {
		return body.cause.source === "review" && key === `${body.event.result}/${account}`;
	}
	return body.cause.source !== "review";
}
function appEvent(event: Entry["body"]["event"]) {
	if (event.kind === "message" || event.kind === "correct" || event.kind === "stop") {
		return { ...event, message: { ...event.message, at: null } };
	}
	if (event.kind === "startTask") {
		return {
			...event,
			instruction: { ...event.instruction, cause: { ...event.instruction.cause, at: null } },
		};
	}
	return event;
}
function isWorkEvent(op: string, headers: Headers) {
	return op === "event" && headers.get("x-runtime-owner")?.startsWith("mentor:work:") === true;
}
export async function receiveMentor(
	env: Env,
	headers: Headers,
	workspace: string,
	key: string,
	raw: unknown,
	op: "event" | "inspect" | "stream" | "control",
) {
	if (isWorkEvent(op, headers)) {
		return receiveWork(env, headers, workspace, key, raw);
	}
	const parsed = { event: notice, inspect, stream, control: z.union([control, transfer]) }[
		op
	].safeParse(raw);
	if (!parsed.success) {
		return Response.json(refused("invalid"));
	}
	const body = parsed.data;
	const account = ("to" in body ? body.to : body.owner).person;
	const audience = headers.get("x-runtime-audience");
	const system =
		"op" in body &&
		(body.op === "erase" || body.op === "import") &&
		headers.get("x-runtime-principal") === "system";
	if (
		!authorized(headers, workspace, account, system) ||
		!(
			audience === "PERSONAL" ||
			(audience === "BOARD" && "event" in body && body.event.kind === "result")
		)
	) {
		return Response.json(refused("denied"));
	}
	const mentor = env.MENTOR.getByName(await sha(JSON.stringify([workspace, account])));
	try {
		if ("event" in body) {
			if (!matches(key, body, account)) {
				return Response.json(refused("invalid"));
			}
			return Response.json(await mentor.accept({ workspace, audience, generation: 1, body }));
		}
		if ("query" in body) {
			return Response.json(await mentor.inspect(body.query));
		}
		if ("after" in body) {
			return Response.json(await mentor.frame(body.conversation, body.after));
		}
		if (body.op === "import") {
			return Response.json(system ? await mentor.restore(workspace, body) : refused("denied"));
		}
		return Response.json(await mentor.control(body.op, body.cursor));
	} catch {
		return new Response(null, { status: 503 });
	}
}

export class Mentor extends DurableObject<Env> {
	private session?: Promise<Awaited<ReturnType<Mentor["open"]>>>;
	private readonly active = new Set<number>();
	private get journal() {
		return new Journal(this.ctx.storage.kv);
	}
	// Work addresses hold only the opaque names of subscribed objects. The personal object
	// remains the authority for rule state, occurrence identity and access to Work.
	targets() {
		return this.journal.rows<string>("target:");
	}
	listen(name: string, enabled: boolean) {
		const key = `target:${name}`;
		if (enabled) {
			this.ctx.storage.kv.put(key, name);
		} else {
			this.ctx.storage.kv.delete(key);
		}
	}
	private routing: Promise<void> = Promise.resolve(undefined);
	private async routes() {
		const previous = this.routing;
		const { promise, resolve } = Promise.withResolvers<undefined>();
		this.routing = promise;
		try {
			await previous;
			await this.syncRoutes();
		} finally {
			resolve(undefined);
		}
	}
	private async syncRoutes() {
		const { kv } = this.ctx.storage;
		const identity = kv.get<{ workspace: string; person: string }>("identity");
		if (!identity) {
			return;
		}
		const work = this.journal.watches();
		const previous = kv.get<string[]>("watching") ?? [];
		const pending = kv.get<string[]>("watching-pending") ?? [];
		if (
			pending.length === 0 &&
			work.size === previous.length &&
			previous.every((id) => work.has(id))
		) {
			return;
		}
		const targets = [...new Set([...work, ...previous, ...pending])];
		kv.put("watching-pending", targets);
		const name = await sha(JSON.stringify([identity.workspace, identity.person]));
		for (const target of targets) {
			const index = await workIndex(this.env, identity.workspace, target);
			await index.listen(name, work.has(target));
		}
		kv.put("watching", [...work]);
		kv.delete("watching-pending");
	}
	async changed(workspace: string, key: string, event: z.infer<typeof occasion>) {
		const { kv } = this.ctx.storage;
		const identity = kv.get<{ workspace: string; person: string }>("identity");
		if (
			!identity ||
			identity.workspace !== workspace ||
			!this.journal.watches(event.event).has(event.work)
		) {
			return;
		}
		const cause = { source: "integration", id: key, at: event.at };
		const index = `cause:${await sha(JSON.stringify([cause.source, key]))}`;
		if (kv.get(index) !== undefined) {
			return;
		}
		const access = new Access(this.env, workspace, identity.person);
		const pin = await access.trigger(event.work, event.revision);
		if (!pin) {
			return;
		}
		const outcome = await this.accept({
			workspace,
			audience: "PERSONAL",
			generation: 1,
			body: {
				to: { kind: "mentor", person: identity.person },
				cause,
				event: { kind: event.event, pin },
			},
		});
		if (!outcome.ok && kv.get(index) === undefined && kv.get<boolean>("revoked") !== true) {
			throw new Error("Unacknowledged occasion");
		}
	}
	private closing?: Promise<void>;
	// Pi shutdown waits for outstanding work. Holding the durable object input gate here
	// would also block the completion that lets Pi shut down.
	private async reset() {
		if (this.ctx.storage.kv.get<boolean>("reset") !== true) {
			return;
		}
		await (this.closing ??= this.closeSession().finally(() => {
			this.closing = undefined;
		}));
	}
	private async closeSession() {
		const { storage } = this.ctx;
		if (storage.kv.get<boolean>("reset") !== true) {
			return;
		}
		if (this.session) {
			const activeSession = await this.session;
			await activeSession.harness.close(cx);
		}
		this.session = undefined;
		storage.transactionSync(() => {
			// Pi's transcript includes tool output and summaries. Rebuild from the retained messages.
			// Finish the catalog read before changing the schema.
			const tables = storage.sql
				.exec<{ name: string }>(
					"SELECT name FROM sqlite_master WHERE type='table' AND name GLOB 'pi_*'",
				)
				.toArray();
			for (const { name } of tables) {
				if (!/^pi_[a-z_]+$/u.test(name)) {
					throw new Error("Unexpected session table");
				}
				storage.sql.exec(`DROP TABLE "${name}"`);
			}
			storage.kv.delete("reset");
		});
	}
	async restore(workspace: string, body: z.infer<typeof transfer>) {
		return this.ctx.blockConcurrencyWhile(async () =>
			success(await restore(this.ctx.storage, this.journal, workspace, body)),
		);
	}
	async accept(entry: Entry) {
		const { cause, event, to } = entry.body;
		const index = `cause:${await sha(JSON.stringify([cause.source, cause.id]))}`;
		// App retries receive a fresh server timestamp. The id and submitted content define the request.
		const digest = await sha(
			JSON.stringify(cause.source === "app" ? [to, event.kind, appEvent(event)] : entry),
		);
		await this.reset();
		const result = await this.ctx.blockConcurrencyWhile(async () => {
			const { storage } = this.ctx;
			if (storage.kv.get<boolean>("revoked") === true) {
				return refused("gone");
			}
			if (storage.kv.get<{ closed: boolean }>("import")?.closed === false) {
				return refused("conflict");
			}
			const previous = storage.kv.get<{ digest: string; position: number }>(index);
			if (previous) {
				return previous.digest === digest ? acknowledged(previous.position) : refused("conflict");
			}
			await storage.setAlarm(Date.now() + 1);
			try {
				const accepted = storage.transactionSync(() => {
					const { journal } = this;
					const position = journal.next();
					storage.kv.put("identity", { workspace: entry.workspace, person: to.person });
					if (entry.audience === "BOARD" && event.kind === "result") {
						journal.enqueue(
							cause,
							{ kind: "app", id: `board:${event.review}` },
							"Review this board result.",
							{ review: event.review, result: event.result, board: true },
						);
					} else {
						journal.apply(entry.body);
					}
					storage.kv.put(index, { digest, position });
					return position;
				});
				return acknowledged(accepted);
			} catch (error) {
				if (error === rejected) {
					return refused("conflict");
				}
				throw error;
			}
		});
		await this.reset();
		if (
			event.kind === "editAutomation" ||
			event.kind === "conversation" ||
			cause.source === "integration"
		) {
			await this.routes();
		}
		return result;
	}
	async inspect(query: Inspection) {
		if (this.ctx.storage.kv.get<boolean>("revoked") === true) {
			return refused("gone");
		}
		const { journal } = this;
		return success({
			position: journal.position,
			page: { state: "available", value: journal.inspect(query) },
		});
	}
	async frame(roomId: string, after: number) {
		if (this.ctx.storage.kv.get<boolean>("revoked") === true) {
			return refused("gone");
		}
		const msg = this.journal
			.rows<Message & { position: number }>("message:")
			.find((m) => m.position > after && m.conversation.id === roomId);
		return success(
			msg
				? {
						state: "available",
						value: {
							kind: "message",
							position: msg.position,
							conversation: roomId,
							turn: msg.nativeId,
							generation: 1,
							message: msg.nativeId,
							revision: msg.revision,
						},
					}
				: { state: "unavailable" },
		);
	}
	async control(op: string, cursor?: string) {
		const { storage } = this.ctx;
		if (op === "erase" || op === "revoke" || op === "stop") {
			storage.kv.put("revoked", true);
			await this.routes();
			await storage.deleteAlarm();
			this.journal.reset();
			await this.reset();
			if (op === "erase") {
				await storage.deleteAll();
				storage.kv.put("revoked", true);
			}
			return success({ state: "canceled" });
		}
		return this.ctx.blockConcurrencyWhile(async () => {
			if (op === "export") {
				const page = [
					...storage.kv.list({
						startAfter: cursor,
						limit: 50,
					}),
				];
				const rows = page.filter(([key]) =>
					/^(?:room|message|activity|note|task|rule|read):/u.test(key),
				);
				return success({
					state: "finished",
					rows,
					cursor: page.length === 50 ? page.at(-1)?.[0] : undefined,
				});
			}
			const active = this.journal.pending().length > 0 ? "running" : "waiting";
			return success({
				state: storage.kv.get<boolean>("revoked") === true ? "canceled" : active,
			});
		});
	}
	private async open(access: Access) {
		const { storage } = this.ctx;
		const { registry, task, rememberDiscussion } = capabilities(storage, this.journal, access);
		const models = () =>
			sessionModels(
				[
					"mentor",
					"mentor-app",
					...new Set(
						this.journal
							.pending()
							.filter((t) => t.board === true)
							.map((t) => t.room.id),
					),
				],
				async (request, call, modelId) => {
					const review = modelId.startsWith("board:") ? modelId.slice(6) : undefined;
					return metered(
						this.env,
						storage,
						access.forBoard(
							review,
							this.journal.pending().find((t) => t.board === true && t.room.id === modelId)?.result,
						).binding,
						call,
					)(modelId === "mentor-app" ? await access.forApp(request) : request);
				},
			);
		const harness = await openSession(storage, {
			models,
			registry,
			settings: { toolExecution: "sequential", followUpMode: "one-at-a-time" },
		});
		return { harness, task, rememberDiscussion };
	}
	private async room(
		harness: Harness,
		id: string,
		contextRevision?: string,
		app = false,
		concise = false,
	) {
		const { kv } = this.ctx.storage;
		const key = `pi:room:${JSON.stringify([id, contextRevision, app, concise])}`;
		const model = app ? "mentor-app" : "mentor";
		const room = await conversation(
			harness,
			kv.get<ConversationId>(key),
			concise ? `${instructions}\nUse one short, neutral paragraph.` : instructions,
			id.startsWith("board:") ? id : model,
		);
		kv.put(key, room.id);
		return room;
	}
	private prior(turn: Turn) {
		const { journal } = this;
		const notes =
			turn.board === true || turn.room.kind === "shared"
				? undefined
				: journal.inspect({ op: "notes", after: 0 });
		const earlier =
			turn.room.kind === "shared"
				? []
				: journal
						.rows<Message>("message:")
						.filter((m) => m.conversation.id === turn.room.id)
						.slice(-12);
		journal.observe(turn, earlier);
		const claims =
			turn.result !== undefined && turn.board !== true
				? earlier
						.filter((m) => m.sender === "mentor")
						.flatMap((m) =>
							m.text
								.split(/(?<=[.!?])\s+|\n+/u)
								.filter(Boolean)
								.map((text, index) => ({ message: m.nativeId, sentence: index + 1, text })),
						)
				: undefined;
		return { earlier, notes, claims };
	}
	private async run(turn: Turn, harness: Harness, access: Access) {
		const { journal } = this;
		if (this.active.has(turn.position)) {
			return;
		}
		this.active.add(turn.position);
		try {
			if (this.closing) {
				return;
			}
			if (!journal.current(turn)) {
				journal.finish(turn, { state: "refused", reason: "Superseded" });
				return;
			}
			journal.timeline.progress(turn, journal.next(), "THINKING");
			const { concise, ...context } = await access
				.forBoard(turn.board === true ? turn.review : undefined, turn.result)
				.context(turn);
			if (context.result?.run !== undefined) {
				journal.link(turn, context.result.run);
			}
			if (!journal.current(turn)) {
				return;
			}
			if (context.thread) {
				this.ctx.storage.kv.put(`pi:thread:${turn.position}`, context.thread.digest);
				this.ctx.storage.kv.put(
					`pi:shared:${turn.position}`,
					context.thread.messages.map((m) => m.id),
				);
			}
			if (context.discussion) {
				const session = await this.session;
				await session?.rememberDiscussion(turn, context.discussion);
				journal.timeline.used(turn, "REPOSITORY", context.discussion.receipt.status === "complete");
			}
			const room = await this.room(
				harness,
				turn.room.id,
				context.thread?.digest ?? context.profile?.revision,
				turn.cause.source === "app" && turn.room.kind === "app" && turn.result === undefined,
				concise,
			);
			if (!journal.current(turn)) {
				return;
			}
			const { earlier, notes, claims } = this.prior(turn);
			const submission = await room.submit(
				{
					type: "input",
					entry: { kind: "mentor.input", data: turn.position },
					requestId: String(turn.position),
					content: JSON.stringify({
						input: turn.input,
						pageContext: turn.pageContext,
						cause: turn.cause,
						destination: turn.room,
						earlier,
						claims,
						notes,
						...context,
					}),
				},
				cx,
			);
			await submission.wait(cx);
			journal.finish(turn, {
				state: "failed",
				reason: "The turn ended without a reply or a quiet decision.",
			});
		} catch {
			if (!this.closing) {
				journal.finish(turn, { state: "failed", reason: "The turn could not finish." });
			}
		} finally {
			this.active.delete(turn.position);
		}
	}
	private async wakeAfter(work: Promise<unknown>) {
		await work;
		await this.ctx.storage.setAlarm(Date.now() + 1);
	}
	async alarm() {
		const { storage } = this.ctx;
		const identity = storage.kv.get<{ workspace: string; person: string }>("identity");
		if (!identity || storage.kv.get<boolean>("revoked") === true) {
			return;
		}
		await storage.setAlarm(Date.now() + 30_000);
		await this.reset();
		const { journal } = this;
		const next = storage.transactionSync(() => journal.wake(Date.now()));
		await this.routes();
		const access = new Access(this.env, identity.workspace, identity.person);
		const { harness, task } = await (this.session ??= this.open(access));
		harness.resume();
		for (const job of journal.rows<Instruction & { state: string }>("task:")) {
			if (job.state !== "running") {
				continue;
			}
			const key = `pi:task:${JSON.stringify([job.task, job.generation])}`;
			let handle = storage.kv.get<TaskId<string>>(key);
			if (!handle) {
				const room = await this.room(harness, job.conversation);
				handle = await room.commit(
					async (tx) =>
						tx.createTask(task, job, { ownership: { kind: "conversation" }, background: true }),
					cx,
				);
				storage.kv.put(key, handle);
			}
			this.ctx.waitUntil(this.wakeAfter(harness.waitForTask(handle, cx)));
		}
		const first = new Map<string, Turn>();
		for (const turn of journal.pending()) {
			if (!first.has(turn.room.id)) {
				first.set(turn.room.id, turn);
			}
		}
		for (const turn of first.values()) {
			if (!this.active.has(turn.position)) {
				this.ctx.waitUntil(this.wakeAfter(this.run(turn, harness, access)));
			}
		}
		if (first.size === 0 && !harness.wake().active && journal.pending().length === 0) {
			if (Number.isFinite(next)) {
				await storage.setAlarm(next);
			} else {
				await storage.deleteAlarm();
			}
		}
	}
}
