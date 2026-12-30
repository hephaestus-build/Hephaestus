import type {
	Activity,
	Automation,
	Cause,
	Conversation,
	Delivery,
	History,
	HistoryPage,
	Instruction,
	Message,
	TaskResult,
} from "../contract/mentor.ts";
import { equal } from "../schema.ts";
import type { Inspection, Notice } from "./wire.ts";

type Room = Conversation & { archived: boolean };
type Posted = Message & { position: number; vote?: "up" | "down" };
type Note = { id: string; revision: string; text: string };
type Rule = Automation & { next?: number; since: string };
type Job = (Instruction & { state: "running" }) | TaskResult;
export type Turn = {
	position: number;
	cause: Cause;
	room: Conversation;
	run?: string;
	result?: string;
	task?: Instruction;
	rule?: { id: string; version: number };
	input: string;
};
const key = (prefix: string, n: number) => prefix + String(n).padStart(16, "0");
const main = { kind: "app", id: "main" } as const;
export class Rejected extends Error {}
function requireState(ok: unknown): asserts ok {
	if (!ok) throw new Rejected("conflict");
}
function nextDate(time: number, repeat: { rule: string; zone: string }) {
	const local = new Intl.DateTimeFormat("sv-SE", {
		timeZone: repeat.zone,
		dateStyle: "short",
		timeStyle: "medium",
		hourCycle: "h23",
	});
	const wall = (instant: number) => Date.parse(local.format(instant).replace(" ", "T") + "Z");
	const day = repeat.rule === "daily" ? 86400000 : 604800000;
	const target = time + day;
	return target + wall(time) + day - wall(target);
}

// All writes run inside one storage.transactionSync. Each message and occurrence has its own row.
export class Journal {
	private kv: SyncKvStorage;
	constructor(kv: SyncKvStorage) {
		this.kv = kv;
	}
	get position() {
		return this.kv.get<number>("sequence") ?? 0;
	}
	next() {
		const n = this.position + 1;
		this.kv.put("sequence", n);
		return n;
	}
	rows<T>(prefix: string) {
		return Array.from(this.kv.list<T>({ prefix }), ([, value]) => value);
	}
	rooms() {
		return this.rows<Room>("room:");
	}
	room(id: string) {
		return this.kv.get<Room>("room:" + id);
	}
	ensure(route: Conversation) {
		const room = this.room(route.id);
		if (room) {
			const { archived, ...saved } = room;
			requireState(!archived && equal(saved, route));
		} else {
			requireState(!this.kv.get("erased:" + route.id));
			this.kv.put("room:" + route.id, { ...route, archived: false });
		}
	}
	log(activity: Activity) {
		const position = this.next();
		this.kv.put(key("activity:", position), { ...activity, position });
	}
	enqueue(
		cause: Cause,
		room: Conversation,
		input: string,
		extra: Partial<Pick<Turn, "run" | "result" | "rule" | "task">> = {},
	) {
		this.ensure(room);
		const position = this.next();
		const turn: Turn = { position, cause, room, input, ...extra };
		this.kv.put(key("pending:", position), turn);
		return turn;
	}
	turn(position: number) {
		return this.kv.get<Turn>(key("pending:", position));
	}
	pending() {
		return this.rows<Turn>("pending:");
	}
	current(turn: Turn) {
		if (!this.kv.get(key("pending:", turn.position)) || this.room(turn.room.id)?.archived !== false)
			return false;
		if (turn.task) {
			const job = this.job(turn.task.task);
			if (job?.generation !== turn.task.generation || job.state === "canceled") return false;
		}
		if (turn.rule) {
			const rule = this.kv.get<Rule>("rule:" + turn.rule.id);
			if (
				!rule ||
				rule.version !== turn.rule.version ||
				!["enabled", "fulfilled"].includes(rule.state) ||
				(rule.stop.kind === "until" && Date.parse(rule.stop.at) <= Date.now())
			)
				return false;
		}
		return true;
	}
	finish(
		turn: Turn,
		status: Delivery | { state: "quiet" | "deferred"; reason: string },
		text?: string,
	) {
		if (!this.kv.delete(key("pending:", turn.position))) return;
		const decision = String(turn.position);
		const common = {
			cause: turn.cause,
			conversation: turn.room.id,
			decision,
			...(turn.run ? { run: turn.run } : {}),
		};
		if (
			status.state === "quiet" ||
			status.state === "deferred" ||
			status.state === "failed" ||
			status.state === "refused"
		) {
			this.log({ ...common, kind: "decision", state: status.state, reason: status.reason });
			return;
		}
		const copy = "reply:" + decision;
		if (text && (status.state === "confirmed" || status.state === "pending")) {
			this.post({
				conversation: turn.room,
				sender: "mentor",
				nativeId: copy,
				revision: "1",
				at: new Date().toISOString(),
				text,
				attachments: [],
			});
		}
		if (status.state === "confirmed" || status.state === "pending" || status.state === "uncertain")
			this.log({ ...common, kind: "delivery", copy, status });
	}
	post(message: Message) {
		const position = this.next();
		this.kv.put(key("message:", position), { ...message, position });
	}
	history(query: History, room?: Conversation): HistoryPage {
		const permitted = this.rooms().filter(
			(r) => !room || (room.kind === "shared" ? r.id === room.id : r.kind !== "shared"),
		);
		const requested = query.op === "messages" ? [query.conversation] : query.conversations;
		const scope = permitted.filter((r) => !requested || requested.includes(r.id)).map((r) => r.id);
		const omitted = requested?.filter((id) => !scope.includes(id)) ?? [];
		const meta = {
			scope,
			position: this.position,
			omitted,
			coverage: omitted.length ? ("partial" as const) : ("complete" as const),
		};
		if (query.op === "messages") {
			const messages = this.rows<Posted>("message:").filter((m) =>
				scope.includes(m.conversation.id),
			);
			const index = messages.findLastIndex((m) => m.nativeId === query.message);
			if (index < 0) return { ...meta, op: "messages", coverage: "unavailable", messages: [] };
			return {
				...meta,
				op: "messages",
				messages: messages.slice(Math.max(0, index - query.before), index + query.after + 1),
			};
		}
		const matches: Array<Pick<Message, "conversation" | "nativeId" | "revision" | "at">> = [];
		let cursor: string | undefined;
		for (const [, m] of this.kv.list<Posted>({ prefix: "message:", reverse: true })) {
			if (
				!scope.includes(m.conversation.id) ||
				(query.cursor && m.position >= Number(query.cursor)) ||
				(query.from && Date.parse(m.at) < Date.parse(query.from)) ||
				(query.to && Date.parse(m.at) > Date.parse(query.to)) ||
				!m.text.toLowerCase().includes(query.query.toLowerCase())
			)
				continue;
			const { conversation, nativeId, revision, at } = m;
			matches.push({ conversation, nativeId, revision, at });
			if (matches.length === 50) {
				cursor = String(m.position);
				break;
			}
		}
		return {
			...meta,
			op: "search",
			matches,
			...(cursor ? { cursor, coverage: "partial" as const } : {}),
		};
	}
	inspect(q: Inspection) {
		switch (q.op) {
			case "activity":
				return this.rows<Activity & { position: number }>("activity:")
					.filter((row) => row.position > q.after)
					.slice(0, 51);
			case "notes":
				return this.rows<Note>("note:");
			case "conversations":
				return this.rooms();
			case "automations":
				return this.rows<Rule>("rule:").map(({ next, since, ...rule }) => rule);
			default:
				return this.history(q);
		}
	}
	job(id: string) {
		return this.kv.get<Job>("task:" + id);
	}
	update(job: Job, cause: Cause) {
		this.kv.put("task:" + job.task, job);
		this.log({ kind: "task", task: job, cause, conversation: job.conversation });
	}
	complete(result: TaskResult) {
		const job = this.job(result.task);
		if (job?.state !== "running" || job.generation !== result.generation) return false;
		this.update(result, job.cause);
		const room = this.room(job.conversation);
		if (room && !room.archived) {
			const { archived, ...route } = room;
			this.enqueue(job.cause, route, JSON.stringify(result), { task: job });
		}
		return true;
	}
	change(rule: Rule, cause: Cause) {
		this.kv.put("rule:" + rule.id, rule);
		const { next, since, ...automation } = rule;
		this.log({ kind: "automation", automation, cause, conversation: rule.conversation });
	}
	wake(now: number, signal?: { cause: Cause; work: string; event: string }) {
		let earliest = Infinity;
		for (const rule of this.rows<Rule>("rule:")) {
			if (rule.state !== "enabled" && rule.state !== "paused") continue;
			const stop = rule.stop.kind === "until" ? Date.parse(rule.stop.at) : Infinity;
			const cause = {
				source: "automation",
				id: JSON.stringify([rule.id, rule.version, signal?.cause.id ?? rule.next]),
				at: new Date(now).toISOString(),
			};
			if (stop <= now) {
				this.change({ ...rule, state: "expired" }, cause);
				continue;
			}
			earliest = Math.min(earliest, stop);
			if (rule.state === "paused") continue;
			const trigger = rule.trigger;
			if ("work" in trigger) {
				if (
					!signal ||
					signal.work !== trigger.work ||
					signal.event !== trigger.event ||
					Date.parse(signal.cause.at) < Date.parse(rule.since)
				)
					continue;
			} else if (rule.next === undefined || rule.next > now || signal) {
				earliest = Math.min(earliest, rule.next ?? Infinity);
				continue;
			}
			const room = this.room(rule.conversation);
			if (!room || room.archived) {
				this.change({ ...rule, state: "paused" }, cause);
				continue;
			}
			const { archived, ...route } = room;
			this.enqueue(cause, route, rule.instruction, {
				rule: { id: rule.id, version: rule.version },
			});
			if (rule.stop.kind !== "once" && "at" in trigger && trigger.repeat) {
				let next = rule.next ?? now;
				do {
					next = nextDate(next, trigger.repeat);
				} while (next <= now);
				this.change({ ...rule, next }, cause);
				earliest = Math.min(earliest, next);
			} else if (rule.stop.kind === "once" || "at" in trigger)
				this.change({ ...rule, state: "fulfilled" }, cause);
		}
		return earliest;
	}
	apply({ event, cause, to }: Notice) {
		switch (event.kind) {
			case "conversation": {
				const room = event.conversation;
				if (event.op === "open") {
					this.ensure(room);
					break;
				}
				const saved = this.room(room.id);
				requireState(saved?.kind === "app");
				if (event.op === "erase") {
					this.redact(room.id);
					this.kv.delete("room:" + room.id);
					if (room.id !== main.id) this.kv.put("erased:" + room.id, true);
				} else this.kv.put("room:" + room.id, { ...room, archived: event.op === "archive" });
				break;
			}
			case "mark": {
				const msg = this.rows<Posted>("message:").findLast(
					(m) => m.conversation.id === event.conversation && m.nativeId === event.message,
				);
				requireState(msg);
				if (event.op === "erase") this.redact(event.conversation, event.message);
				else if (event.op === "read") this.kv.put("read:" + event.conversation, msg.position);
				else
					this.kv.put(key("message:", msg.position), {
						...msg,
						vote: event.op === "clearVote" ? undefined : event.op,
					});
				break;
			}
			case "note": {
				const old = this.kv.get<Note>("note:" + event.id);
				requireState((old?.revision ?? null) === event.expectedRevision);
				if (old) this.redact();
				if (event.text === null) this.kv.delete("note:" + event.id);
				else {
					requireState(old || this.rows<Note>("note:").length < 100);
					this.kv.put("note:" + event.id, { id: event.id, revision: cause.id, text: event.text });
				}
				break;
			}
			case "editAutomation": {
				const a = event.value,
					old = this.kv.get<Rule>("rule:" + a.id);
				requireState(
					(old?.version ?? null) === event.expectedVersion &&
						a.version === (event.expectedVersion ?? 0) + 1 &&
						old?.state !== "canceled",
				);
				requireState(this.room(a.conversation)?.kind === "app");
				this.change(
					{
						...a,
						since: cause.at,
						...("at" in a.trigger ? { next: Date.parse(a.trigger.at) } : {}),
					},
					cause,
				);
				break;
			}
			case "startTask": {
				const job = event.instruction;
				requireState(
					job.generation === 1 &&
						!this.job(job.task) &&
						equal(cause, job.cause) &&
						this.room(job.conversation)?.kind === "app" &&
						!this.room(job.conversation)?.archived,
				);
				this.update({ ...job, state: "running" }, cause);
				break;
			}
			case "message":
			case "stop":
			case "correct": {
				const msg = event.message,
					room = msg.conversation;
				requireState(msg.sender === to.person);
				this.ensure(room);
				if (event.kind !== "message") {
					requireState(room.kind !== "shared");
					const target = event.target;
					if ("task" in target) {
						const job = this.job(target.task);
						requireState(job?.state === "running" && job.generation === target.generation);
						const next = {
							...job,
							generation: job.generation + 1,
							latestInstruction: { message: msg.nativeId, text: msg.text },
						};
						this.update(
							event.kind === "stop"
								? { ...next, state: "canceled", reason: "Stopped by owner" }
								: next,
							cause,
						);
						this.post(msg);
						break;
					}
					const turn = this.pending().find(
						(t) => t.cause.id === target.turn && t.room.id === room.id,
					);
					requireState(turn);
					this.finish(turn, {
						state: "refused",
						reason: event.kind === "stop" ? "Stopped by owner" : "Superseded",
					});
					if (event.kind === "stop") break;
				}
				this.post(msg);
				this.enqueue(cause, room, msg.text);
				break;
			}
			case "result":
				this.enqueue(cause, main, "Compare the Review with your earlier answers.", {
					result: event.result,
					run: event.review,
				});
				break;
			case "revision":
			case "checks":
			case "reply":
				this.wake(Date.now(), { cause, work: event.pin.work, event: event.kind });
				break;
			case "plan":
				this.enqueue(cause, main, JSON.stringify(event));
				break;
			case "reaction":
			case "delivery": {
				const sent = this.rows<Activity>("activity:").find(
					(a) => a.kind === "delivery" && a.copy === event.copy,
				);
				requireState(sent?.kind === "delivery");
				if (event.kind === "delivery") this.log({ ...sent, cause, status: event.status });
				else {
					const room = this.room(sent.conversation);
					requireState(room);
					const { archived, ...route } = room;
					this.enqueue(cause, route, JSON.stringify(event));
				}
				break;
			}
		}
	}
	redact(room?: string, message?: string) {
		// A model may have read earlier messages in other private rooms. Invalidate those derivatives too.
		const rows = this.rows<Posted>("message:");
		const removed = rows.filter(
			(m) => m.conversation.id === room && (!message || m.nativeId === message),
		);
		const start = removed[0]?.position ?? 0;
		for (const m of rows)
			if (
				removed.includes(m) ||
				(m.sender === "mentor" && m.position >= start && m.conversation.kind !== "shared")
			)
				this.kv.delete(key("message:", m.position));
		for (const [id, row] of this.kv.list<Activity>({ prefix: "activity:" })) {
			if (room === row.conversation && (!message || row.cause.id === message)) this.kv.delete(id);
		}
		for (const [id, job] of this.kv.list<Job>({ prefix: "task:" })) {
			if (room === job.conversation && (!message || job.latestInstruction.message === message))
				this.kv.delete(id);
		}
		for (const [id, rule] of this.kv.list<Rule>({ prefix: "rule:" })) {
			if (room === rule.conversation && !message) this.kv.delete(id);
		}
		for (const prefix of ["pending:", "pi:"]) {
			for (const [id] of this.kv.list({ prefix })) this.kv.delete(id);
		}
		this.kv.put("reset", true);
	}
}
