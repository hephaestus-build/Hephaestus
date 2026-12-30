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
} from "#src/contract/mentor.ts";
import { equal } from "#src/schema.ts";
import { Timeline, type Posted } from "./timeline.ts";
import type { Inspection, Notice } from "./wire.ts";

interface HistoricTurn {
	decision: string;
	kind: "turn";
	state: "DONE" | "FAILED" | "STOPPED";
	cause: Cause;
	run: string;
	conversation: string;
}
type Room = Conversation & { archived: boolean };

interface Note {
	id: string;
	revision: string;
	text: string;
}
interface Signal {
	cause: Cause;
	work: string;
	event: string;
}
type Change<K extends Notice["event"]["kind"]> = Extract<Notice["event"], { kind: K }>;
type Input = Change<"message" | "stop" | "correct">;
export type Rule = Automation & { next?: number; since: string };
export type Job = (Instruction & { state: "running" }) | TaskResult;
function newerRevision(previous: Posted, revision: string, at: string) {
	// An imported revision is a counter until Slack supplies the first edit timestamp.
	if (
		previous.imported === true &&
		previous.edited !== undefined &&
		!previous.revision.includes(".")
	) {
		return Date.parse(at) > Date.parse(previous.edited);
	}
	return Number(revision) > Number(previous.revision);
}
function sameInstruction(job: Job | undefined, input: Instruction) {
	return (
		job?.task === input.task &&
		job.generation === input.generation &&
		job.source === input.source &&
		job.revision === input.revision &&
		job.conversation === input.conversation &&
		equal(job.cause, input.cause) &&
		equal(job.latestInstruction, input.latestInstruction)
	);
}
export interface Turn {
	id: string;
	pageContext?: string;
	position: number;
	cause: Cause;
	room: Conversation;
	run?: string;
	review?: string;
	result?: string;
	board?: boolean;
	replyTo?: string;
	task?: Instruction;
	rule?: { id: string; version: number };
	input: string;
}
const key = (prefix: string, n: number) => prefix + String(n).padStart(16, "0");
const main = { kind: "app", id: "main" } as const;
export const rejected = new Error("Rejected change");
function requireState(ok: unknown): asserts ok {
	if (ok === false || ok === undefined || ok === null) {
		throw rejected;
	}
}
function nextDate(time: number, repeat: { rule: string; zone: string }) {
	const local = new Intl.DateTimeFormat("sv-SE", {
		timeZone: repeat.zone,
		dateStyle: "short",
		timeStyle: "medium",
		hourCycle: "h23",
	});
	const wall = (instant: number) => Date.parse(`${local.format(instant).replace(" ", "T")}Z`);
	const day = repeat.rule === "daily" ? 86_400_000 : 604_800_000;
	const target = time + day;
	return target + wall(time) + day - wall(target);
}

// All writes run inside one storage.transactionSync. Each message and occurrence has its own row.
export class Journal {
	private readonly kv: SyncKvStorage;
	timeline: Timeline;
	constructor(kv: SyncKvStorage) {
		this.kv = kv;
		this.timeline = new Timeline(kv);
	}
	get fenced() {
		return this.kv.get("outgoing") !== undefined || this.kv.get("incoming") !== undefined;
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
		return this.kv.get<Room>(`room:${id}`);
	}
	ensure(route: Conversation) {
		requireState(!route.id.startsWith("board:"));
		if (route.kind === "dm" && !this.room(main.id)) {
			this.ensure(main);
		}
		const room = this.room(route.id);
		if (room) {
			const { archived, ...saved } = room;
			requireState(!archived && equal(saved, route));
		} else {
			requireState(this.kv.get(`erased:${route.id}`) === undefined);
			this.kv.put(`room:${route.id}`, { ...route, archived: false });
			this.timeline.open(route.id);
		}
	}
	log(activity: Activity | HistoricTurn) {
		const position = this.next();
		this.kv.put(key("activity:", position), { ...activity, position });
	}
	enqueue(
		cause: Cause,
		room: Conversation,
		input: string,
		extra: Partial<
			Pick<Turn, "review" | "result" | "rule" | "task" | "board" | "replyTo" | "pageContext">
		> = {},
	) {
		if (extra.board !== true) {
			this.ensure(room);
		}
		const position = this.next();
		const turn: Turn = { id: crypto.randomUUID(), position, cause, room, input, ...extra };
		this.timeline.start(turn);
		this.kv.put(key("pending:", position), turn);
		return turn;
	}
	link(turn: Turn, run: string) {
		if (!this.current(turn)) {
			throw new Error("Superseded");
		}
		turn.run = run;
		this.kv.put(key("pending:", turn.position), turn);
	}
	turn(position: number) {
		return this.kv.get<Turn>(key("pending:", position));
	}
	pending() {
		return this.rows<Turn>("pending:");
	}
	current(turn: Turn) {
		if (
			this.fenced ||
			this.kv.get<boolean>("revoked") === true ||
			this.kv.get(key("pending:", turn.position)) === undefined ||
			(turn.board !== true && this.room(turn.room.id)?.archived !== false)
		) {
			return false;
		}
		if (turn.task) {
			const job = this.job(turn.task.task);
			if (
				!sameInstruction(job, turn.task) ||
				job?.state === "canceled" ||
				turn.room.id !== turn.task.conversation ||
				!equal(turn.cause, turn.task.cause)
			) {
				return false;
			}
		}
		if (turn.rule) {
			const rule = this.kv.get<Rule>(`rule:${turn.rule.id}`);
			if (
				!rule ||
				rule.version !== turn.rule.version ||
				!["enabled", "fulfilled"].includes(rule.state) ||
				(rule.stop.kind === "until" && Date.parse(rule.stop.at) <= Date.now())
			) {
				return false;
			}
		}
		return true;
	}
	finish(
		turn: Turn,
		status: Delivery | { state: "quiet"; reason: string } | { state: "deferred"; reason: string },
		text?: string,
	) {
		if (!this.kv.delete(key("pending:", turn.position))) {
			return;
		}
		this.timeline.end(
			turn,
			this.next(),
			status.state,
			"reason" in status ? status.reason : undefined,
		);
		const decision = String(turn.position);
		const common = {
			cause: turn.cause,
			conversation: turn.room.id,
			decision,
			...(turn.run === undefined ? {} : { run: turn.run }),
			...(turn.review === undefined ? {} : { review: turn.review }),
		};
		if (
			status.state === "quiet" ||
			status.state === "deferred" ||
			status.state === "failed" ||
			status.state === "refused"
		) {
			this.log({
				...common,
				kind: "decision",
				state: status.state,
				reason: turn.board === true ? "Board review" : status.reason,
			});
			return;
		}
		const copy = `reply:${decision}`;
		if (
			turn.board !== true &&
			text !== undefined &&
			(status.state === "confirmed" || status.state === "pending")
		) {
			this.post(
				{
					conversation: turn.room,
					sender: "mentor",
					nativeId: copy,
					revision: "1",
					at: new Date().toISOString(),
					text,
					attachments: [],
				},
				this.kv.get<number[]>(`pi:uses:${turn.position}`),
				turn,
			);
		}
		this.log({ ...common, kind: "delivery", copy, status });
		const receipt = this.kv.get<{ cause: Cause; status: Delivery }>(`settled:${copy}`);
		if (receipt) {
			this.kv.delete(`settled:${copy}`);
			this.timeline.settle(turn.id, this.next(), receipt.status.state);
			this.log({ ...common, kind: "delivery", copy, ...receipt });
		}
	}
	observe(turn: Turn, messages: readonly Message[]) {
		const name = `pi:uses:${turn.position}`;
		const uses = new Set(this.kv.get<number[]>(name));
		for (const message of messages) {
			if ("position" in message && typeof message.position === "number") {
				uses.add(message.position);
			}
		}
		this.kv.put(name, [...uses]);
	}
	post(message: Message, uses?: number[], turn?: Turn) {
		const position = this.next();
		this.kv.put(key("message:", position), {
			...message,
			position,
			id: crypto.randomUUID(),
			turnId: turn?.id,
			result: turn?.result,
		});
		if (uses) {
			this.kv.put(key("uses:", position), uses);
		}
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
			coverage: omitted.length > 0 ? ("partial" as const) : ("complete" as const),
		};
		if (query.op === "messages") {
			const messages = this.rows<Posted>("message:").filter((m) =>
				scope.includes(m.conversation.id),
			);
			const index = messages.findLastIndex((m) => m.nativeId === query.message);
			if (index === -1) {
				return { ...meta, op: "messages", coverage: "unavailable", messages: [] };
			}
			return {
				...meta,
				op: "messages",
				messages: messages.slice(Math.max(0, index - query.before), index + query.after + 1),
			};
		}
		const matches: Pick<Message, "conversation" | "nativeId" | "revision" | "at">[] = [];
		let cursor: string | undefined;
		for (const [, m] of this.kv.list<Posted>({ prefix: "message:", reverse: true })) {
			if (
				m.deleted === true ||
				!scope.includes(m.conversation.id) ||
				(query.cursor !== undefined && m.position >= Number(query.cursor)) ||
				(query.from !== undefined && Date.parse(m.at) < Date.parse(query.from)) ||
				(query.to !== undefined && Date.parse(m.at) > Date.parse(query.to)) ||
				!m.text.toLowerCase().includes(query.query.toLowerCase())
			) {
				continue;
			}
			const { conversation, nativeId, revision, at } = m;
			matches.push({ conversation, nativeId, revision, at, ...this.timeline.location(m) });
			if (matches.length === 50) {
				cursor = String(m.position);
				break;
			}
		}
		return {
			...meta,
			op: "search",
			matches,
			...(cursor === undefined ? {} : { cursor, coverage: "partial" as const }),
		};
	}
	inspect(q: Inspection) {
		switch (q.op) {
			case "timeline": {
				return this.timeline.inspect(q, this.position);
			}
			case "room": {
				return {
					id: q.conversation,
					position: this.position,
					lastRead: this.kv.get(`read:${q.conversation}`),
					turns: this.pending()
						.filter((t) => t.room.id === q.conversation)
						.map((t) => t.cause.id),
				};
			}
			case "entries": {
				const content: Posted[] = [];
				for (const [, m] of this.kv.list<Posted>({ prefix: "message:", reverse: true })) {
					if (
						m.conversation.id !== q.conversation ||
						(q.cursor !== undefined && m.position >= Number(q.cursor))
					) {
						continue;
					}
					if (content.length === q.size) {
						return { content, nextCursor: String(content.at(-1)?.position) };
					}
					content.push(m);
				}
				return { content };
			}
			case "activity": {
				return this.rows<Activity & { position: number }>("activity:")
					.filter((row) => row.position > q.after)
					.slice(0, 51);
			}
			case "notes": {
				return this.rows<Note>("note:");
			}
			case "conversations": {
				return this.rooms();
			}
			case "automations": {
				return this.rows<Rule>("rule:").map(({ next: _next, since: _since, ...rule }) => rule);
			}
			case "messages":
			case "search": {
				return this.history(q);
			}
		}
	}
	job(id: string) {
		return this.kv.get<Job>(`task:${id}`);
	}
	update(job: Job, cause: Cause) {
		this.kv.put(`task:${job.task}`, job);
		this.log({ kind: "task", task: job, cause, conversation: job.conversation });
	}
	complete(result: TaskResult) {
		const job = this.job(result.task);
		if (
			this.fenced ||
			this.kv.get<boolean>("revoked") === true ||
			job?.state !== "running" ||
			!sameInstruction(job, result)
		) {
			return false;
		}
		this.update(result, job.cause);
		const room = this.room(job.conversation);
		if (room && !room.archived) {
			const { archived: _archived, ...route } = room;
			this.enqueue(job.cause, route, JSON.stringify(result), { task: job });
		}
		return true;
	}
	change(rule: Rule, cause: Cause) {
		this.kv.put(`rule:${rule.id}`, rule);
		const { next: _next, since: _since, ...automation } = rule;
		this.log({ kind: "automation", automation, cause, conversation: rule.conversation });
	}
	watches(event?: string) {
		const work = new Set<string>();
		if (this.kv.get<boolean>("revoked") !== true) {
			for (const rule of this.rows<Rule>("rule:")) {
				if (
					rule.state === "enabled" &&
					"work" in rule.trigger &&
					(event === undefined || rule.trigger.event === event)
				) {
					work.add(rule.trigger.work);
				}
			}
		}
		return work;
	}
	private activate(rule: Rule, cause: Cause, now: number, signal?: Signal) {
		const { trigger } = rule;
		const room = this.room(rule.conversation);
		if (!room || room.archived) {
			this.change({ ...rule, state: "paused" }, cause);
			return Infinity;
		}
		const { archived: _archived, ...route } = room;
		this.enqueue(
			cause,
			route,
			signal
				? JSON.stringify({
						instruction: rule.instruction,
						work: signal.work,
						event: signal.event,
						occurrence: signal.cause,
					})
				: rule.instruction,
			{
				rule: { id: rule.id, version: rule.version },
			},
		);
		if (rule.stop.kind !== "once" && "at" in trigger && trigger.repeat) {
			let next = rule.next ?? now;
			do {
				next = nextDate(next, trigger.repeat);
			} while (next <= now);
			this.change({ ...rule, next }, cause);
			return next;
		} else if (rule.stop.kind === "once" || "at" in trigger) {
			this.change({ ...rule, state: "fulfilled" }, cause);
		}
		return Infinity;
	}
	wake(now: number, signal?: Signal) {
		let earliest = Infinity;
		for (const rule of this.rows<Rule>("rule:")) {
			if (rule.state !== "enabled" && rule.state !== "paused") {
				continue;
			}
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
			if (rule.state === "paused") {
				continue;
			}
			const { trigger } = rule;
			if ("work" in trigger) {
				if (
					!signal ||
					signal.work !== trigger.work ||
					signal.event !== trigger.event ||
					Date.parse(signal.cause.at) < Date.parse(rule.since)
				) {
					continue;
				}
			} else if (rule.next === undefined || rule.next > now || signal) {
				earliest = Math.min(earliest, rule.next ?? Infinity);
				continue;
			}
			earliest = Math.min(earliest, this.activate(rule, cause, now, signal));
		}
		return earliest;
	}
	private revise({ event, cause, to }: Notice) {
		const update = event.kind === "message" ? event.message : undefined;
		const channel =
			update?.conversation.id ??
			(event.kind === "mark" && event.op === "erase" ? event.conversation : undefined);
		const ts = update?.nativeId ?? (event.kind === "mark" ? event.message : undefined);
		requireState(channel !== undefined && channel.startsWith("dm:") && ts !== undefined);
		if (update) {
			requireState(
				update.sender === to.person &&
					update.conversation.kind === "dm" &&
					channel === `dm:${update.conversation.connection}:${update.conversation.channel}`,
			);
		}
		const locator = `${channel}:${ts}`;
		const previous = this.rows<Posted>("message:").find((m) => {
			if (m.sender !== to.person) {
				return false;
			}
			if (m.imported === true) {
				return this.kv.get(`slack:${m.id}`) === locator;
			}
			return (
				m.nativeId === ts &&
				m.conversation.kind === "dm" &&
				(m.conversation.id === channel || m.conversation.id.startsWith(`${channel}:`))
			);
		});
		if (!previous || previous.deleted === true) {
			return;
		}
		if (update && !newerRevision(previous, update.revision, cause.at)) {
			return;
		}
		this.redact(previous.conversation.id, previous.nativeId);
		if (update) {
			if (previous.imported === true) {
				this.kv.put(`slack:${previous.id}`, locator);
			}
			this.kv.put(key("message:", previous.position), {
				...previous,
				text: update.text,
				revision: update.revision,
				edited: cause.at,
				change: this.next(),
				turnId: undefined,
			});
		}
	}
	private conversation(event: Change<"conversation">) {
		const room = event.conversation;
		if (event.op === "open") {
			this.ensure(room);
			return;
		}
		const saved = this.room(room.id);
		if (!saved && event.op === "erase") {
			return;
		}
		requireState(saved?.kind === "app");
		if (event.op === "erase") {
			for (const child of this.rooms()) {
				if (
					this.kv.get(`parent:${child.id}`) === room.id ||
					(room.id === main.id && child.kind === "dm")
				) {
					this.redact(child.id);
					this.kv.delete(`room:${child.id}`);
				}
			}
			this.redact(room.id);
			this.kv.delete(`room:${room.id}`);
			if (room.id !== main.id) {
				this.kv.put(`erased:${room.id}`, true);
			}
		} else {
			this.kv.put(`room:${room.id}`, { ...room, archived: event.op === "archive" });
		}
	}
	private mark(event: Change<"mark">, to: Notice["to"]) {
		if (event.op === "read" && event.message.startsWith("at:")) {
			this.timeline.mark(event.message.slice(3), event.conversation);
			return;
		}
		const msg = this.rows<Posted>("message:").findLast(
			(m) => m.conversation.id === event.conversation && m.nativeId === event.message,
		);
		requireState(msg);
		if (event.op !== "read" && event.op !== "erase") {
			requireState(msg.sender === "mentor");
		}
		if (event.op === "erase") {
			requireState(msg.sender === to.person);
			if (msg.deleted === true) {
				return;
			}
			this.redact(event.conversation, event.message);
		} else if (event.op === "read") {
			this.kv.put(`read:${event.conversation}`, msg.at);
		} else {
			this.kv.put(key("message:", msg.position), {
				...msg,
				change: this.next(),
				vote: event.op === "clearVote" ? undefined : event.op,
			});
		}
	}
	private note(event: Change<"note">, cause: Cause) {
		const old = this.kv.get<Note>(`note:${event.id}`);
		requireState((old?.revision ?? null) === event.expectedRevision);
		if (old) {
			this.reset();
		}
		if (event.text === null) {
			this.kv.delete(`note:${event.id}`);
		} else {
			requireState(old !== undefined || this.rows<Note>("note:").length < 100);
			this.kv.put(`note:${event.id}`, { id: event.id, revision: cause.id, text: event.text });
		}
	}
	private editRule(event: Change<"editAutomation">, cause: Cause) {
		const a = event.value;
		const old = this.kv.get<Rule>(`rule:${a.id}`);
		requireState(
			(old?.version ?? null) === event.expectedVersion &&
				a.version === (event.expectedVersion ?? 0) + 1 &&
				old?.state !== "canceled",
		);
		if (a.conversation === main.id) {
			this.ensure(main);
		}
		requireState(this.room(a.conversation)?.kind === "app");
		this.change(
			{
				...a,
				since: cause.at,
				...("at" in a.trigger ? { next: Date.parse(a.trigger.at) } : {}),
			},
			cause,
		);
	}
	private startTask(event: Change<"startTask">, cause: Cause) {
		const job = event.instruction;
		if (job.conversation === main.id) {
			this.ensure(main);
		}
		requireState(
			job.generation === 1 &&
				!this.job(job.task) &&
				equal(cause, job.cause) &&
				this.room(job.conversation)?.kind === "app" &&
				this.room(job.conversation)?.archived === false,
		);
		this.update({ ...job, state: "running" }, cause);
	}
	private receipt(event: Change<"reaction" | "delivery">, cause: Cause) {
		const sent = this.rows<Activity>("activity:").find(
			(a) => a.kind === "delivery" && a.copy === event.copy,
		);
		if (event.kind === "delivery") {
			requireState(cause.source === "delivery");
			if (sent?.kind !== "delivery") {
				// The outbox can settle before the enqueue acknowledgement returns.
				if (
					this.pending().some(
						(t) => t.cause.source === "slack" && `reply:${t.position}` === event.copy,
					)
				) {
					this.kv.put(`settled:${event.copy}`, { cause, status: event.status });
				}
				return;
			}
			const posted = this.rows<Posted>("message:").find((m) => m.nativeId === event.copy);
			if (posted?.turnId !== undefined) {
				this.timeline.settle(posted.turnId, this.next(), event.status.state);
			}
			this.log({ ...sent, cause, status: event.status });
		} else {
			requireState(sent?.kind === "delivery");
			const room = this.room(sent.conversation);
			requireState(room);
			const { archived: _archived, ...route } = room;
			this.enqueue(cause, route, JSON.stringify(event));
		}
	}
	private steer(event: Input, cause: Cause, to: Notice["to"]) {
		const msg = event.message;
		const room = msg.conversation;
		if (event.kind === "message" && room.kind === "dm" && cause.source === "slack") {
			const command = /^(?:stop|cancel)\s+task:(?<task>[a-z0-9-]+)\s*$/iu.exec(msg.text);
			const match =
				command ?? /^(?:for my running check )?task:(?<task>[a-z0-9-]+)[,:]\s+\S/iu.exec(msg.text);
			if (match?.groups?.task !== undefined) {
				const job = this.job(match.groups.task);
				if (job) {
					requireState(Date.parse(cause.at) >= Date.parse(job.cause.at));
					this.apply({
						cause,
						to,
						event: {
							kind: command ? "stop" : "correct",
							target: { task: job.task, generation: job.generation },
							message: msg,
						},
					});
					return true;
				}
			}
		}
		if (event.kind === "stop" && "turn" in event.target) {
			const id = event.target.turn;
			const state = this.timeline.state(id);
			if (state && state.conversation === room.id) {
				if (state.finishedAt === undefined) {
					const turn = this.pending().find((t) => t.id === id);
					requireState(turn);
					this.finish(turn, { state: "refused", reason: "Stopped by owner" });
				}
				return true;
			}
		}
		return false;
	}
	private changeTask(
		target: { task: string; generation: number },
		msg: Input["message"],
		cause: Cause,
		stop: boolean,
	) {
		const job = this.job(target.task);
		requireState(
			job &&
				job.generation === target.generation &&
				(job.state === "running" ||
					this.pending().some(
						(turn) => turn.task?.task === job.task && turn.task.generation === job.generation,
					)),
		);
		const next = {
			task: job.task,
			source: job.source,
			revision: job.revision,
			cause: job.cause,
			conversation: job.conversation,
			state: "running" as const,
			generation: job.generation + 1,
			latestInstruction: { message: msg.nativeId, text: msg.text },
		};
		this.update(stop ? { ...next, state: "canceled", reason: "Stopped by owner" } : next, cause);
		this.post(msg);
	}
	private input(event: Input, cause: Cause, to: Notice["to"]) {
		const msg = event.message;
		const room = msg.conversation;
		requireState(msg.sender === to.person);
		if (this.steer(event, cause, to)) {
			return;
		}
		if (room.kind === "app" && room.id !== main.id && !this.room(room.id)) {
			const parent = this.rows<Posted>("message:").find(
				(m) =>
					m.id === msg.replyTo &&
					m.conversation.kind === "app" &&
					!m.conversation.id.startsWith("thread:"),
			);
			requireState(parent && msg.replyTo !== undefined && room.id === `thread:${msg.replyTo}`);
			this.kv.put(`parent:${room.id}`, parent.conversation.id);
		}
		this.ensure(room);
		if (event.kind !== "message") {
			requireState(room.kind !== "shared");
			const { target } = event;
			if ("task" in target) {
				this.changeTask(target, msg, cause, event.kind === "stop");
				return;
			}
			const turn = this.pending().find(
				(t) => (t.id === target.turn || t.cause.id === target.turn) && t.room.id === room.id,
			);
			requireState(turn);
			this.finish(turn, {
				state: "refused",
				reason: event.kind === "stop" ? "Stopped by owner" : "Superseded",
			});
			if (event.kind === "stop") {
				return;
			}
		}
		const pending = this.enqueue(cause, room, msg.text, {
			replyTo: msg.replyTo,
			pageContext: msg.pageContext,
		});
		this.post(msg, undefined, pending);
	}
	apply({ event, cause, to }: Notice): void {
		if (cause.source === "slack-edit") {
			this.revise({ event, cause, to });
			return;
		}
		switch (event.kind) {
			case "conversation": {
				this.conversation(event);
				break;
			}
			case "mark": {
				this.mark(event, to);
				break;
			}
			case "note": {
				this.note(event, cause);
				break;
			}
			case "editAutomation": {
				this.editRule(event, cause);
				break;
			}
			case "startTask": {
				this.startTask(event, cause);
				break;
			}
			case "message":
			case "stop":
			case "correct": {
				this.input(event, cause, to);
				break;
			}
			case "result": {
				this.enqueue(
					cause,
					main,
					"Compare each numbered sentence of your earlier answers with this Review. Withdraw or qualify a contradicted sentence now. Say what the evidence demonstrates and what remains untested.",
					{
						result: event.result,
						review: event.review,
					},
				);
				break;
			}
			case "revision":
			case "checks":
			case "reply": {
				this.wake(Date.now(), { cause, work: event.pin.work, event: event.kind });
				break;
			}
			case "plan": {
				this.enqueue(cause, main, JSON.stringify(event));
				break;
			}
			case "reaction":
			case "delivery": {
				this.receipt(event, cause);
				break;
			}
		}
	}
	reset() {
		for (const [id] of this.kv.list({ prefix: "pi:" })) {
			this.kv.delete(id);
		}
		this.kv.put("reset", true);
	}
	private removeMessages(room: string, message?: string) {
		const removed = new Set<number>();
		const ids = new Set<string>();

		for (const row of this.rows<Posted>("message:")) {
			const direct =
				row.conversation.id === room && (message === undefined || row.nativeId === message);
			const uses = this.kv.get<number[]>(key("uses:", row.position));
			if (
				!direct &&
				!(row.imported === true && row.turnId !== undefined && ids.has(row.turnId)) &&
				uses?.some((pos) => removed.has(pos)) !== true
			) {
				continue;
			}

			removed.add(row.position);
			ids.add(row.nativeId);
			if (row.turnId !== undefined) {
				ids.add(row.turnId);
				this.kv.delete(`status:${row.turnId}`);
			}
			if (message !== undefined && direct && row.sender !== "mentor") {
				this.kv.put(key("message:", row.position), {
					...row,
					text: "",
					pageContext: undefined,
					deleted: true,
					attachments: [],
					change: this.next(),
				});
			} else {
				this.kv.delete(key("message:", row.position));
			}
			this.kv.delete(key("uses:", row.position));
			this.kv.delete(`basis:${row.nativeId}`);
			if (row.imported === true) {
				this.kv.delete(`slack:${row.id}`);
			}
		}
		return { removed, ids };
	}
	private removeArchive(room: string, ids: Set<string>, message?: string) {
		if (message === undefined) {
			this.timeline.forget(room);
			this.kv.delete(`read:${room}`);
			this.kv.delete(`conversation:${room}`);
			this.kv.delete(`parent:${room}`);
			const metadata = this.kv.get<{ id: string }>(`metadata:${room}`);
			if (metadata) {
				this.kv.delete(`original:${metadata.id}`);
			}
			this.kv.delete(`metadata:${room}`);
		}
		for (const [id, archive] of this.kv.list<{ basis?: string; turn?: string; id: string }>({
			prefix: `archive:${room}:`,
		})) {
			if (
				message === undefined ||
				ids.has(archive.id) ||
				(archive.basis !== undefined && ids.has(archive.basis)) ||
				(archive.turn !== undefined && ids.has(archive.turn))
			) {
				this.kv.delete(id);
			}
		}
	}
	redact(room: string, message?: string) {
		this.kv.put("epoch", this.timeline.epoch + 1);
		const { removed, ids } = this.removeMessages(room, message);
		this.removeArchive(room, ids, message);
		const erased = (conversation: string, id: string) =>
			conversation === room && (message === undefined || ids.has(id));
		for (const [id, row] of this.kv.list<Activity>({ prefix: "activity:" })) {
			if (
				erased(row.conversation, row.cause.id) ||
				(row.kind === "delivery" && ids.has(row.copy)) ||
				(row.kind === "task" && erased(row.conversation, row.task.latestInstruction.message))
			) {
				this.kv.delete(id);
			}
		}
		for (const [id, job] of this.kv.list<Job>({ prefix: "task:" })) {
			if (erased(job.conversation, job.latestInstruction.message)) {
				this.kv.delete(id);
			}
		}
		for (const [id, rule] of this.kv.list<Rule>({ prefix: "rule:" })) {
			if (room === rule.conversation && message === undefined) {
				this.kv.delete(id);
			}
		}
		for (const turn of this.pending()) {
			if (
				erased(turn.room.id, turn.cause.id) ||
				(turn.room.id === room && message !== undefined && turn.cause.id.endsWith(`:${message}`)) ||
				this.kv.get<number[]>(`pi:uses:${turn.position}`)?.some((pos) => removed.has(pos)) === true
			) {
				this.kv.delete(key("pending:", turn.position));
				this.kv.delete(`status:${turn.id}`);
			}
		}
		this.reset();
	}
}
