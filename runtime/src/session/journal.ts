import { z } from "zod";
import type { Java, TurnEnd, Unfinished } from "#src/contract/boundary.ts";
import type { Cause } from "#src/contract/review.ts";
import type {
	Act,
	Conversation,
	Copied,
	Delivery,
	Entry,
	Envelope,
	History,
	HistoryPage,
	Input,
	Recorded,
	Said,
	Surface,
} from "#src/contract/session.ts";
import type { Together } from "#src/together/contract.ts";
import type { Address, Ref } from "#src/together/forms.ts";

import { Memory, refused } from "./memory.ts";
import { opens } from "./readers.ts";
import { Timeline, interruptions, paused, tries, type Link, type Posted } from "./timeline.ts";
import type { Inspection } from "./wire.ts";

export const self = "hephaestus";
export const rejected = refused;
type Change<K extends Input["kind"]> = Extract<Input, { kind: K }>;
// A call to Java that changes something. While the turn is open it keeps what was asked and
// what came back, so a transcript that is built again continues the turn and repeats nothing.
interface Call {
	op: string;
	key: string;
	request: object;
	// The request is the one that left, word for word. Without an answer it is sent again as
	// it is, before the model is asked anything more: the model could ask in other words, and
	// that would be a second act.
	sent?: true;
	result?: unknown;
	// The answer came after the tool had failed, so the transcript does not hold it.
	late?: true;
	// The item whose plan entries a `take` holds under this key.
	item?: string;
}
// What a turn read from the database.
export type Seen = Omit<Together["read"]["request"], "session">;
export interface Turn {
	id: string;
	position: number;
	cause: Cause;
	room: string;
	// The key of the input that started it: the app finds its submission by it.
	request: string;
	// The last wake that an earlier turn had read. A failed turn gives its wakes back.
	woke: number;
	seen: Seen;
	// An edit addresses the original delivery even if its first receipt was lost.
	replaces?: string;
	asked?: Pick<
		Said,
		"nativeId" | "surface" | "sender" | "replyTo" | "about" | "unreadFile" | "text"
	>;
	// For each item, the number of its news that this turn decided on. The revision is
	// there while the turn knows it.
	numbers: Record<string, { n: number; revision?: string }>;
	// Ids of problems, plan entries and threads that the turn read. A text for a person names none.
	known: string[];
	calls: Call[];
	// Raised when the transcript is built again, and for each new try.
	epoch: number;
	try: number;
	// How often the process stopped while the model had this turn.
	stops?: number;
	// The requests to the model that this turn made, and when it made the first one.
	used?: { steps: number; since: number };
	// What earlier turns that read the same news spent. See `Cost`.
	before?: Pick<Cost, "steps" | "ms">;
	copied?: Copied;
	// A text for a person went back to the model once, because it named what is internal.
	returned?: true;
	// The model heard once that it would end without a word about the plan entries that it holds.
	holds?: true;
}
// What the unread news up to the wake `upTo` cost, over every turn that read it: requests to the
// model, time, and turns that failed. News that arrives later has a count of its own.
interface Cost {
	upTo: number;
	steps: number;
	ms: number;
	failures: number;
}
// A call that the session owes Java, written in the same step as its reason.
type Debt =
	| { op: "reply"; key: string; body: Omit<Java["reply"]["request"], "owner" | "text"> }
	| { op: "read"; key: string; body: Together["read"]["request"] }
	| { op: "removed"; key: string; body: Together["removed"]["request"] }
	| { op: "spoken"; key: string; body: Together["spoken"]["request"] }
	| { op: "ended"; key: string; body: { turn: string; end: TurnEnd; unfinished?: Unfinished } };
export type Owed = Debt & { n: number };
export type End = Delivery | { state: "quiet" | "stopped" | "superseded"; reason: string };
// The limits of one cause: of one question, or of the news that a session read together. They hold
// over all tries, all turns, and every stop of the process. A model that is asked this often does
// not come to an end. One answer of a slow model can take 25 minutes.
export const steps = 40;
export const longest = 3_600_000;
// So many turns for the same news may fail because a call threw. The waits between them add up to
// half an hour, so the news outlives a short failure of the provider.
export const failures = 4;
// After a release of the emergency stop, a shared session goes on within this time.
const pause = 300_000;
const limits = { steps: "The turn used too many steps.", time: "The turn took too long." };
// The model answered and called no tool that ends a turn. Another turn would do the same again.
export const undecided = "The turn ended without a decision.";
const closing = new Set<string>([limits.steps, limits.time, undecided]);
const key = (prefix: string, n: number) => prefix + String(n).padStart(16, "0");
function requireState(ok: unknown): asserts ok {
	if (ok === false || ok === undefined || ok === null) {
		throw rejected;
	}
}
// The ids in news that the model has read: `problem:<problem>`, `thread:<id>`, `entry:<key>`.
export function learn(turn: Turn, news: readonly { touches: readonly string[] }[]) {
	const ids = news.flatMap(({ touches }) =>
		touches.flatMap((touch) => {
			const at = touch.indexOf(":");
			return ["problem", "thread", "entry"].includes(touch.slice(0, at))
				? [touch.slice(at + 1)]
				: [];
		}),
	);
	turn.known = [...new Set([...turn.known, ...ids])];
}
const actor = (cause: Cause) => (cause.source === "person" ? cause.id : undefined);
// The tool of a direct message. The tool keeps what is said there, and its admins can read it. So a
// turn there knows only what was said there. A turn in the app knows the whole conversation.
export const toolOf = (surface: Surface | undefined) =>
	surface?.kind === "tool" ? surface.conversation : undefined;
// The transcript of a turn. A direct message of a tool has its own: the app's never gets there.
export const transcriptOf = ({ room, asked }: Turn) => {
	const place = toolOf(asked?.surface);
	return place === undefined ? room : `${room}/${place}`;
};
// The epoch in which the model got a turn. A later process that finds it again knows that the one before stopped.
const asking = (position: number) => `pi:asking:${String(position)}`;
// The calls of a turn that look at other work and have no answer yet, each with the time of its start.
const looking = (position: number) => `pi:looking:${String(position)}:`;
const both = (one: Copied | undefined, other: Copied): Copied => ({
	from: one && Date.parse(one.from) < Date.parse(other.from) ? one.from : other.from,
	to: one && Date.parse(one.to) > Date.parse(other.to) ? one.to : other.to,
	items:
		(one && one.items === undefined) || other.items === undefined
			? undefined
			: [...new Set([...(one?.items ?? []), ...other.items])],
});
const locator = (surface: Extract<Said["surface"], { kind: "tool" }>, nativeId: string) =>
	JSON.stringify([surface.conversation, surface.place, nativeId]);

// The stable UUID also addresses the delivery in the tool.
export const replyId = (turn: Turn) =>
	turn.asked?.surface.kind === "tool" ? (turn.replaces ?? turn.id) : `reply:${turn.position}`;
// All writes run inside one storage.transactionSync. Each entry, message and turn has its own row.
export class Journal {
	private readonly kv: SyncKvStorage;
	readonly timeline: Timeline;
	readonly memory: Memory;
	readonly address: Address;
	// The conversation that a wake is read in.
	readonly standing: Conversation;
	constructor(kv: SyncKvStorage, address: Address, standing: Conversation) {
		this.kv = kv;
		this.address = address;
		this.standing = standing;
		this.timeline = new Timeline(kv);
		this.memory = new Memory(kv);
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
		return this.rows<Conversation>("room:");
	}
	room(id: string) {
		return this.kv.get<Conversation>(`room:${id}`);
	}
	open(id: string) {
		const room = this.room(id);
		if (room) {
			requireState(room.state === "open");
			return room;
		}
		requireState(this.kv.get(`erased:${id}`) === undefined);
		if (id !== this.standing.id && !this.room(this.standing.id)) {
			this.open(this.standing.id);
		}
		// Every conversation of this package has the circle of the standing one.
		const opened = { ...this.standing, id };
		this.kv.put(`room:${id}`, opened);
		this.timeline.open(id);
		return opened;
	}
	record(cause: Cause, body: Recorded | Act, at = new Date().toISOString()) {
		const n = this.next();
		this.kv.put(key("entry:", n), { n, at, cause, body } satisfies Entry);
		return n;
	}
	entry(n: number) {
		return this.kv.get<Entry>(key("entry:", n));
	}
	owe(debt: Debt) {
		const n = this.next();
		this.kv.put(key("owed:", n), { ...debt, n } satisfies Owed);
	}
	owed() {
		return this.rows<Owed>("owed:");
	}
	paid(owed: Owed) {
		this.kv.delete(key("owed:", owed.n));
	}
	// When a turn failed, the next one waits: one minute, then five times as long.
	get retryAt() {
		return this.kv.get<{ at: number }>("retry")?.at ?? 0;
	}
	// A wake that no turn has read yet.
	get unread() {
		return (
			(this.kv.get<number>("woken") ?? 0) > (this.kv.get<number>("read") ?? 0) &&
			this.kv.get<boolean>("parked") !== true &&
			this.room(this.standing.id)?.state !== "closed"
		);
	}
	// The newest wake that arrived.
	get woken() {
		return this.kv.get<number>("woken") ?? 0;
	}
	// The newest wake whose requests without a review have a decision.
	get decided() {
		return this.kv.get<number>("decided") ?? 0;
	}
	set decided(woken: number) {
		this.kv.put("decided", woken);
	}
	// Another try would do the same again. What is unread waits for the next wake, which reads it all.
	park() {
		this.kv.put("parked", true);
		this.kv.delete("retry");
	}
	// One more request to the model. It is stored before it goes out, so a try or a stop of the
	// process does not start the count again. False: the turn has ended.
	step(position: number) {
		const turn = this.turn(position);
		if (!turn || this.overdue(turn)) {
			return false;
		}
		const used = turn.used ?? { steps: 0, since: Date.now() };
		if (used.steps + (turn.before?.steps ?? 0) >= steps) {
			this.finish(turn, { state: "failed", reason: limits.steps });
			return false;
		}
		this.save({ ...turn, used: { ...used, steps: used.steps + 1 } });
		return true;
	}
	// An admin stopped the instance. The question of a person is not asked again later. A work
	// session reads its news again after the release. The refused request costs nothing.
	pause({ position }: Turn) {
		const turn = this.turn(position);
		if (!turn) {
			return;
		}
		if (turn.used) {
			this.save({ ...turn, used: { ...turn.used, steps: turn.used.steps - 1 } });
		}
		this.finish(turn, { state: "stopped", reason: paused });
		if (turn.woke > 0 && turn.asked === undefined && !this.address.startsWith("personal:")) {
			this.kv.put("retry", { at: Date.now() + pause, paused });
		} else if (turn.woke > 0) {
			this.park();
		}
	}
	// Ends a turn whose cause took too long.
	overdue(turn: Turn) {
		if (
			turn.used === undefined ||
			Date.now() - turn.used.since + (turn.before?.ms ?? 0) < longest
		) {
			return false;
		}
		this.finish(turn, { state: "failed", reason: limits.time });
		return true;
	}
	// The turn takes every wake up to now.
	private claim(turn: Turn) {
		const read = this.kv.get<number>("read") ?? 0;
		const woken = this.kv.get<number>("woken") ?? 0;
		if (woken <= read) {
			return;
		}
		if (turn.woke === 0) {
			const known = this.kv.get<Cost>("cost");
			const cost =
				known && known.upTo > read ? known : { upTo: woken, steps: 0, ms: 0, failures: 0 };
			this.kv.put("cost", cost);
			turn.woke = read + 1;
			// The question of a person is new, whatever the news cost before.
			turn.before = turn.asked === undefined ? { steps: cost.steps, ms: cost.ms } : undefined;
		}
		this.kv.put("read", woken);
	}
	// The turn decided nothing about the news that it took. Another turn reads the news again, until
	// it has cost too much: then the news stays read, and only something new starts a turn. That
	// turn still finds it in the inbox. Returns whether this was the last turn.
	private release(turn: Turn, end: End) {
		const cost = this.kv.get<Cost>("cost");
		if (turn.woke === 0 || !cost) {
			return false;
		}
		const failed = end.state !== "stopped" && end.state !== "superseded";
		const next = {
			...cost,
			steps: cost.steps + (turn.used?.steps ?? 0),
			ms: cost.ms + (turn.used ? Date.now() - turn.used.since : 0),
			failures: cost.failures + (failed ? 1 : 0),
		};
		if (failed && (next.failures === failures || ("reason" in end && closing.has(end.reason)))) {
			this.kv.put("read", cost.upTo);
			this.kv.delete("cost");
			this.kv.delete("retry");
			return true;
		}
		this.kv.put("read", turn.woke - 1);
		this.kv.put("cost", next);
		if (failed) {
			this.kv.put("retry", { at: Date.now() + 60_000 * 5 ** (next.failures - 1) });
		}
		return false;
	}
	// Whether this turn already did something that lasts.
	acted({ position }: Turn) {
		return this.turn(position)?.calls.some(
			({ op, result }) =>
				["say", "leave"].includes(op) &&
				z.object({ ok: z.literal(true) }).safeParse(result).success,
		);
	}
	// Starts the turn that reads the inbox, when a wake is unread and no turn will read it.
	wake(now = Date.now()) {
		if (
			now < this.retryAt ||
			!this.unread ||
			this.pending().some((turn) => turn.room === this.standing.id)
		) {
			return;
		}
		const woken = this.kv.get<number>("woken") ?? 0;
		const at = new Date(now).toISOString();
		const cause = this.entry(woken)?.cause ?? { source: "event", id: "wake", at };
		const turn = this.enqueue(cause, this.standing.id, at, `wake:${woken}`);
		this.claim(turn);
		this.save(turn);
		return turn;
	}
	enqueue(cause: Cause, room: string, at: string, request: string, asked?: Turn["asked"]) {
		this.open(room);
		const position = this.next();
		const turn: Turn = {
			id: crypto.randomUUID(),
			position,
			cause,
			room,
			request,
			woke: 0,
			seen: { items: [] },
			asked,
			numbers: {},
			known: [],
			calls: [],
			epoch: 0,
			try: 1,
		};
		this.timeline.start(turn, at);
		this.kv.put(key("pending:", position), turn);
		return turn;
	}
	// Everything that arrived is read together: this turn answers every wake up to now.
	begin(turn: Turn, seen: Seen, news: Together["inbox"]["response"]["news"] = []) {
		if (turn.room === this.standing.id) {
			this.claim(turn);
		}
		turn.seen = seen;
		// An item without news stands at the number that an earlier turn read.
		for (const [name, read] of this.kv.list<Turn["numbers"][string]>({ prefix: "number:" })) {
			turn.numbers[name.slice(7)] ??= read;
		}
		for (const { item, n, revision, news: rows } of news) {
			turn.numbers[item] = { n, revision };
			learn(turn, rows);
		}
		this.save(turn);
	}

	// A turn that started again meanwhile is another one: what the old one still learns is not kept.
	save(turn: Turn) {
		if (this.stands(turn)) {
			this.kv.put(key("pending:", turn.position), turn);
		}
	}
	private stands(turn: Turn) {
		return this.turn(turn.position)?.epoch === turn.epoch;
	}
	private restart(turn: Turn) {
		this.kv.put(key("pending:", turn.position), { ...turn, epoch: turn.epoch + 1 });
	}
	// A call is written with its key before it leaves. The key names the turn and what is
	// asked: the same call again, after a stop of the process or in a new transcript, has
	// the same key, and Java answers it as the first time.
	call(turn: Turn, op: string, callKey: string, request: object, item?: string) {
		if (!this.stands(turn)) {
			throw new Error("Superseded");
		}
		if (!turn.calls.some((call) => call.key === callKey)) {
			turn.calls.push({ op, key: callKey, request, item });
			this.save(turn);
		}
		if (this.kv.get(`call:${callKey}`) === undefined) {
			this.kv.put(`call:${callKey}`, { room: turn.room, turn: turn.id });
			this.record(turn.cause, {
				kind: "act",
				act: "call",
				conversation: turn.room,
				turn: turn.id,
				op,
				key: callKey,
			});
		}
	}
	sending(turn: Turn, callKey: string, request: object) {
		const call = turn.calls.find((one) => one.key === callKey);
		if (!call || !this.stands(turn)) {
			throw new Error("Superseded");
		}
		call.request = request;
		call.sent = true;
		this.save(turn);
	}
	answer(turn: Turn, callKey: string, result: unknown, late?: true) {
		const call = turn.calls.find((one) => one.key === callKey);
		if (call) {
			call.result = result;
			call.late = late;
			this.save(turn);
		}
	}
	// Whether the model got this answer to this call before in the turn. A call that runs again
	// after a stop of the process is the same call.
	heard(position: number, callId: string, asked: string, answer: string) {
		const name = `pi:said:${position}`;
		const before = this.kv.get<Record<string, { callId: string; answer: string }>>(name) ?? {};
		const first = before[asked];
		if (first?.answer === answer) {
			return first.callId !== callId;
		}
		this.kv.put(name, { ...before, [asked]: { callId, answer } });
		return false;
	}
	// The serious findings that a turn left open, once for each. The call that was told them
	// is told them again when it runs again.
	remind(keys: readonly string[], callId: string, tells: boolean) {
		return keys.filter((name) => {
			const told = this.kv.get<string>(name);
			if (told === undefined && tells) {
				this.kv.put(name, callId);
			}
			return told === undefined || told === callId;
		});
	}
	// Until the read returns, the set of items that can appear in the transcript is unknown.
	async questionRead<T>(call: string, fetch: () => Promise<T>, items: (result: T) => string[]) {
		const marker = `pi:question:${call}`;
		const from = this.kv.get<string>(marker) ?? new Date().toISOString();
		this.kv.put(marker, from);
		try {
			const result = await fetch();
			if (this.kv.get<string>(marker) === undefined) {
				throw new Error("Source removed");
			}
			const shown = items(result);
			if (shown.length > 0) {
				const name = "pi:copied:question";
				this.kv.put(
					name,
					both(this.kv.get<Copied>(name), {
						from,
						to: new Date().toISOString(),
						items: shown,
					}),
				);
			}
			return result;
		} finally {
			this.kv.delete(marker);
		}
	}
	// A call of this turn starts to look at other work. What it shows is known when it ends.
	looks(position: number, call: string) {
		this.kv.put(`${looking(position)}${call}`, new Date().toISOString());
	}
	// The call has its answer. It showed these items, or nobody can say which.
	looked(position: number, call: string, items?: readonly string[]) {
		const name = `${looking(position)}${call}`;
		const to = new Date().toISOString();
		const from = this.kv.get<string>(name) ?? to;
		this.kv.delete(name);
		if (items?.length !== 0) {
			this.took(position, { from, to, items });
		}
	}
	// The transcript of this turn took up a text of other work now, or a text that rests on one.
	took(position: number, copied: Copied) {
		const turn = this.turn(position);
		if (turn) {
			turn.copied = both(turn.copied, copied);
			this.save(turn);
			const name = `pi:copied:${transcriptOf(turn)}`;
			this.kv.put(name, both(this.kv.get<Copied>(name), turn.copied));
		}
	}
	// What the words of this turn can hold a copy of.
	copied(turn: Turn) {
		return this.kv.get<Copied>(`pi:copied:${transcriptOf(turn)}`);
	}
	turn(position: number) {
		return this.kv.get<Turn>(key("pending:", position));
	}
	pending() {
		return this.rows<Turn>("pending:");
	}
	current(turn: Turn) {
		return (
			!this.fenced &&
			this.kv.get<boolean>("revoked") !== true &&
			this.stands(turn) &&
			this.room(turn.room)?.state === "open"
		);
	}
	// A personal session holds a plan entry only while it speaks. Java learns the end from a call that is owed.
	// Without a text the answer never came.
	private settle(turn: Turn, text?: string, receipt?: string) {
		const outcome =
			text === undefined
				? { outcome: "free" as const }
				: { outcome: "said" as const, text, ...(receipt === undefined ? {} : { receipt }) };
		for (const call of turn.calls) {
			if (call.op === "take" && call.item !== undefined) {
				this.owe({
					op: "spoken",
					key: `${call.key}/${outcome.outcome}`,
					body: { item: call.item, personal: this.address, token: call.key, ...outcome },
				});
			}
		}
	}
	// The model gets the turn now. Returns whether an earlier process gave it the same try and stopped.
	asks({ position, epoch }: Turn) {
		const stopped = this.kv.get<number>(asking(position)) === epoch;
		this.kv.put(asking(position), epoch);
		return stopped;
	}
	// The turn ended without a decision: the process stopped during a model call, the model
	// could not answer, or it called no tool. What the turn did has keys, so it can run again.
	again(tried: Turn, reason: string, stopped = false) {
		const turn = this.turn(tried.position);
		// A turn whose transcript was built again meanwhile runs again anyway.
		if (!turn || turn.epoch !== tried.epoch) {
			return;
		}
		const next = stopped
			? { ...turn, stops: (turn.stops ?? 0) + 1 }
			: { ...turn, try: turn.try + 1 };
		if (next.try > tries || next.stops === interruptions) {
			this.finish(turn, { state: "failed", reason });
			return;
		}
		this.kv.delete(`pi:input:${turn.position}`);
		this.restart(next);
	}
	finish({ position }: Turn, end: End, text?: string, links?: Link[]) {
		// The stored turn knows every call that it made. The caller's copy can be older.
		const turn = this.turn(position);
		if (!turn) {
			return;
		}
		this.kv.delete(key("pending:", position));
		this.kv.delete(`pi:said:${position}`);
		this.kv.delete(asking(position));
		for (const [name] of this.kv.list({ prefix: looking(position) })) {
			this.kv.delete(name);
		}
		const reason = "reason" in end ? end.reason : undefined;
		this.timeline.end(turn, this.next(), end.state, reason);
		const stands = end.state === "confirmed" || end.state === "pending";
		const entry = stands ? this.spoke(turn, end, text, links) : undefined;
		this.settle(turn, stands ? text : undefined, entry);
		const decided = stands || end.state === "quiet";
		this.report(turn, end, !decided && this.release(turn, end));
		if (decided) {
			if (turn.seen.items.length > 0) {
				this.owe({
					op: "read",
					key: JSON.stringify([this.address, turn.id, "read"]),
					body: { session: this.address, ...turn.seen },
				});
			}
			for (const [item, read] of Object.entries(turn.numbers)) {
				this.kv.put(`number:${item}`, read);
			}
			this.kv.delete("retry");
			this.kv.delete("cost");
		}
		if (stands) {
			return;
		}
		const act = end.state === "quiet" ? "quiet" : "failed";
		this.record(turn.cause, {
			kind: "act",
			conversation: turn.room,
			turn: turn.id,
			act: end.state === "stopped" || end.state === "superseded" ? "stopped" : act,
			reason: reason ?? end.state,
		});
	}
	// `over`: no turn reads this news again by itself, so the plan says why nothing was decided.
	private report({ id, seen }: Turn, end: End, over: boolean) {
		const stopped = end.state === "stopped" || end.state === "superseded";
		const reason = "reason" in end ? end.reason : end.state;
		const missed = reason === limits.steps || reason === limits.time ? "limited" : "failed";
		const stands = end.state === "confirmed" || end.state === "pending" || end.state === "quiet";
		const outcome = stands ? "decided" : missed;
		this.owe({
			op: "ended",
			key: JSON.stringify([this.address, id, "ended"]),
			body: {
				turn: id,
				end: stopped ? "stopped" : outcome,
				...(over ? { unfinished: { reason, items: seen.items.map(({ item }) => item) } } : {}),
			},
		});
	}
	private spoke(turn: Turn, end: End, text: string | undefined, links?: Link[]) {
		const copy = replyId(turn);
		let entry;
		if (text !== undefined) {
			entry = this.post(
				{
					conversation: turn.room,
					surface: turn.asked?.surface ?? { kind: "app" },
					sender: self,
					nativeId: copy,
					revision: "1",
					at: new Date().toISOString(),
					text,
					attachments: [],
					...(links === undefined || links.length === 0 ? {} : { links }),
				},
				this.kv.get<number[]>(`pi:uses:${turn.position}`),
				turn,
			);
		}
		this.record(turn.cause, {
			kind: "act",
			conversation: turn.room,
			turn: turn.id,
			act: "said",
			message: copy,
		});
		const settled = this.kv.get<Change<"receipt">>(`settled:${turn.id}`);
		if (settled) {
			this.kv.delete(`settled:${turn.id}`);
			this.timeline.settle(turn.id, this.next(), settled.state);
		}
		return end.state === "confirmed" &&
			end.nativeId === copy &&
			toolOf(turn.asked?.surface) === undefined
			? entry
			: undefined;
	}
	// What an answer rests on: its question and what the model could read. A transcript that
	// goes on holds everything before it, and the answer before this one already rests on that.
	rests(turn: Turn, given: readonly Posted[], fresh: boolean) {
		const place = toolOf(turn.asked?.surface);
		const room = this.messages(turn.room).filter((m) => toolOf(m.surface) === place);
		const last = room.findLastIndex((m) => m.sender === self);
		this.observe(turn, [
			...given,
			...(fresh ? [] : room.slice(Math.max(0, last))),
			...room.filter((m) => m.turnId === turn.id),
		]);
	}
	// The newest message that the model of this turn could read.
	newest(turn: Turn) {
		return Math.max(0, ...(this.kv.get<number[]>(`pi:uses:${turn.position}`) ?? []));
	}
	observe(turn: Turn, messages: readonly Said[]) {
		const name = `pi:uses:${turn.position}`;
		const uses = new Set(this.kv.get<number[]>(name));
		for (const message of messages) {
			if ("position" in message && typeof message.position === "number") {
				uses.add(message.position);
				const { copied } = this.kv.get<Posted>(key("message:", message.position)) ?? {};
				if (copied) {
					this.took(turn.position, copied);
				}
			}
		}
		this.kv.put(name, [...uses]);
	}
	post(message: Said & Pick<Posted, "links">, uses?: number[], turn?: Turn) {
		const direct = message.sender === self && message.surface.kind === "tool";
		const prior =
			direct && turn?.replaces !== undefined
				? this.messages(message.conversation).find(
						(m) => m.sender === self && m.nativeId === turn.replaces,
					)
				: undefined;
		const position = prior?.position ?? this.next();
		const id = direct ? message.nativeId : crypto.randomUUID();
		this.kv.put(key("message:", position), {
			...message,
			...(prior ? { at: prior.at, edited: message.at, change: this.next() } : {}),
			position,
			id,
			turnId: turn?.id,
			copied: message.sender === self && turn ? this.copied(turn) : undefined,
		});
		if (uses) {
			this.kv.put(key("uses:", position), uses);
		}
		return id;
	}
	messages(room: string) {
		return this.rows<Posted>("message:").filter((m) => m.conversation === room);
	}
	// The message that a thread hangs on.
	head(room: string) {
		return room.startsWith("thread:")
			? this.rows<Posted>("message:").find((m) => m.id === room.slice(7) && m.deleted !== true)
			: undefined;
	}
	// A conversation finds only what all its readers may open, and a direct message only its own.
	history(query: History, from: Conversation, place?: string): HistoryPage {
		const permitted = this.rooms().filter((r) => opens(from.readers, r.readers) === "yes");
		const requested = query.op === "messages" ? [query.conversation] : query.conversations;
		const scope = permitted.filter((r) => !requested || requested.includes(r.id)).map((r) => r.id);
		const shown = (m: Posted) =>
			scope.includes(m.conversation) && (place === undefined || toolOf(m.surface) === place);
		const omitted = requested?.filter((id) => !scope.includes(id)) ?? [];
		const meta = {
			scope,
			position: this.position,
			omitted,
			coverage: omitted.length > 0 ? ("partial" as const) : ("complete" as const),
		};
		if (query.op === "messages") {
			const messages = this.rows<Posted>("message:").filter(shown);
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
		const matches: Pick<Said, "conversation" | "nativeId" | "revision" | "at">[] = [];
		let cursor: string | undefined;
		for (const [, m] of this.kv.list<Posted>({ prefix: "message:", reverse: true })) {
			if (
				m.deleted === true ||
				!shown(m) ||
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
				return this.timeline.inspect(q, this.position, this.standing.id);
			}
			case "room": {
				return {
					id: q.conversation,
					position: this.position,
					lastRead: this.kv.get(`read:${q.conversation}`),
					turns: this.pending()
						.filter((t) => t.room === q.conversation)
						.map((t) => t.id),
				};
			}
			case "waits": {
				return this.pending().some((turn) =>
					turn.calls.some(
						(call) => call.key === q.call && call.sent === true && call.result === undefined,
					),
				);
			}
			case "entries": {
				const content: Posted[] = [];
				for (const [, m] of this.kv.list<Posted>({ prefix: "message:", reverse: true })) {
					if (
						m.conversation !== q.conversation ||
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
			case "journal": {
				return this.rows<Entry>("entry:")
					.filter((row) => row.n > q.after)
					.slice(0, 51);
			}
			case "notes": {
				return this.memory.current();
			}
			case "conversations": {
				return this.rooms();
			}
			case "messages":
			case "search": {
				return this.history(q, this.standing);
			}
		}
	}
	private said({ message }: Change<"said">, cause: Cause, at: string, request: string) {
		const { conversation } = message;
		const room = this.room(conversation) ?? this.standing;
		requireState(
			message.sender !== self &&
				(room.members.length === 0 || room.members.includes(message.sender)),
		);
		if (conversation !== this.standing.id && !this.room(conversation)) {
			const parent = this.rows<Posted>("message:").find(
				(m) => m.id === message.replyTo && !m.conversation.startsWith("thread:"),
			);
			requireState(
				parent && message.replyTo !== undefined && conversation === `thread:${message.replyTo}`,
			);
			this.kv.put(`parent:${conversation}`, parent.conversation);
		}
		const { nativeId, surface, sender, replyTo, about, unreadFile, text } = message;
		// A direct message of a tool shows nothing of the app, so it names nothing of it either.
		requireState(about === undefined || surface.kind === "app");
		const turn = this.enqueue(cause, conversation, at, request, {
			nativeId,
			surface,
			sender,
			replyTo,
			about,
			unreadFile,
			text,
		});
		this.post(message, undefined, turn);
		this.record(cause, { kind: "said", conversation, message: nativeId, sender }, at);
	}
	// The message that has this place in a tool. Hephaestus's own words are never asked for so.
	private fromTool({ surface, nativeId }: Change<"edited" | "unsaid">, sender?: string) {
		const place = locator(surface, nativeId);
		return this.rows<Posted>("message:").find((m) => {
			if (m.sender === self || (sender !== undefined && m.sender !== sender)) {
				return false;
			}
			return m.surface.kind === "tool" && locator(m.surface, m.nativeId) === place;
		});
	}
	private revise(event: Change<"edited">, cause: Cause, at: string, request: string) {
		const person = actor(cause);
		requireState(person !== undefined);
		const previous = this.fromTool(event, person);
		if (
			!previous ||
			(event.text !== null &&
				(previous.deleted === true ||
					!Number.isFinite(Number(event.revision)) ||
					!(Number(event.revision) > Number(previous.revision))))
		) {
			return;
		}
		if (event.text === null) {
			this.remove([previous], false);
		} else {
			const pending = this.pending().find((t) => t.id === previous.turnId);
			const reply = this.messages(previous.conversation).find(
				(m) => m.sender === self && m.turnId === previous.turnId,
			);
			if (pending) {
				this.finish(pending, { state: "superseded", reason: "Edited" });
			}
			const { nativeId, surface, sender, replyTo, unreadFile } = previous;
			const turn = this.enqueue(cause, previous.conversation, at, request, {
				nativeId,
				surface,
				sender,
				replyTo,
				unreadFile,
				text: event.text,
			});
			turn.replaces = reply?.nativeId ?? pending?.replaces ?? previous.turnId;
			this.save(turn);
			if (reply) {
				this.blank({ ...reply, turnId: turn.id });
			}
			this.kv.put(key("message:", previous.position), {
				...previous,
				text: event.text,
				revision: event.revision,
				edited: at,
				turnId: turn.id,
				change: this.next(),
			});
			this.memory.lost([{ kind: "message", id: previous.nativeId }]);
			this.reset();
		}
		this.record(cause, {
			kind: "edited",
			conversation: previous.conversation,
			message: previous.nativeId,
			sender: person,
		});
	}
	private conversation(event: Change<"conversation">) {
		if (event.op === "open") {
			this.open(event.id);
			return;
		}
		const saved = this.room(event.id);
		if (!saved && event.op === "erase") {
			return;
		}
		requireState(saved);
		if (event.op === "erase") {
			for (const child of this.rooms()) {
				if (this.kv.get(`parent:${child.id}`) === event.id) {
					this.redact(child.id);
					this.kv.delete(`room:${child.id}`);
				}
			}
			this.redact(event.id);
			this.kv.delete(`room:${event.id}`);
			if (event.id !== this.standing.id) {
				this.kv.put(`erased:${event.id}`, true);
			}
		} else {
			this.kv.put(`room:${event.id}`, {
				...saved,
				state: event.op === "archive" ? "closed" : "open",
			});
		}
	}
	private mark(event: Change<"mark">, cause: Cause) {
		if (event.op === "read" && event.message.startsWith("at:")) {
			this.timeline.mark(event.message.slice(3), event.conversation);
			return;
		}
		const msg = this.rows<Posted>("message:").findLast(
			(m) => m.conversation === event.conversation && m.nativeId === event.message,
		);
		requireState(msg);
		if (event.op === "erase") {
			requireState(msg.sender === actor(cause));
			this.redact(event.conversation, event.message);
		} else if (event.op === "read") {
			this.kv.put(`read:${event.conversation}`, msg.at);
		} else {
			requireState(msg.sender === self);
			this.kv.put(key("message:", msg.position), {
				...msg,
				change: this.next(),
				vote: event.op === "clearVote" ? undefined : event.op,
			});
		}
	}
	private note(event: Change<"note">, cause: Cause) {
		const person = actor(cause);
		requireState(person !== undefined);
		const old = this.memory.get(event.id);
		// A person writes a note of their own, and corrects or ends a note about them.
		requireState(!old || old.about.includes(person) || old.by === person);
		if (event.text === null) {
			requireState(old && old.revision === event.expectedRevision);
			this.memory.end(event.id, "corrected");
		} else {
			this.memory.write(
				{
					id: event.id,
					text: event.text,
					sources: [],
					about: [person],
					readers: old?.readers ?? { people: [person] },
					by: person,
				},
				event.expectedRevision,
			);
		}
		if (old) {
			this.reset();
		}
		this.record(cause, { kind: "note", id: event.id, by: person });
	}
	private stop(event: Change<"stop">) {
		const state = this.timeline.state(event.turn);
		const turn = this.pending().find((t) => t.id === event.turn && t.room === event.conversation);
		if (turn) {
			this.finish(turn, { state: "stopped", reason: "Stopped by owner" });
			return;
		}
		requireState(state?.conversation === event.conversation && state.finishedAt !== undefined);
	}
	// Ends what this session holds about a person or a tool account. Returns what it ended.
	forget(subject: string) {
		this.kv.put(`gone:${subject}`, true);
		const named = this.rows<Posted>("message:").filter((m) => m.sender === subject);
		const notes = this.memory.forget(subject) + this.remove(named, true);
		let entries = 0;
		for (const [name, row] of this.kv.list<Entry>({ prefix: "entry:" })) {
			if (actor(row.cause) === subject || ("sender" in row.body && row.body.sender === subject)) {
				this.kv.delete(name);
				entries += 1;
			}
		}
		return { notes, entries, messages: named.length };
	}
	// Whether the message came over a connection that ended after it was written.
	forgot({ surface, at }: Pick<Said, "surface" | "at">) {
		const end =
			surface.kind === "tool" ? this.kv.get<string>(`forgot:${surface.conversation}`) : undefined;
		return end !== undefined && Date.parse(at) <= Date.parse(end);
	}
	// A transcript can hold what a tool showed, so all of them go too.
	private forgetTool({ connection }: Change<"forget">, at: string) {
		const name = `forgot:${connection}`;
		const known = this.kv.get<string>(name);
		if (known === undefined || Date.parse(known) < Date.parse(at)) {
			this.kv.put(name, at);
		}
		this.remove(
			this.rows<Posted>("message:").filter((m) => this.forgot(m)),
			true,
		);
	}
	// Removes each answer and ends each note that was written after a look in this time. If the end names items,
	// what rests only on other items stays.
	private uncopy(gone: Copied) {
		const { items } = gone;
		const during = (copied: Copied | undefined) =>
			copied !== undefined &&
			Date.parse(copied.from) <= Date.parse(gone.to) &&
			Date.parse(copied.to) >= Date.parse(gone.from) &&
			(items === undefined ||
				copied.items === undefined ||
				copied.items.some((item) => items.includes(item)));
		let told =
			[...this.kv.list<Copied>({ prefix: "pi:copied:" })].some(([, copied]) => during(copied)) ||
			[...this.kv.list<string>({ prefix: "pi:question:" })].some(
				([, from]) => Date.parse(from) <= Date.parse(gone.to),
			);
		for (const { id, copied } of this.memory.current()) {
			if (during(copied)) {
				this.memory.end(id, "source gone");
				told = true;
			}
		}
		for (const turn of this.pending()) {
			// A call without an answer can hold the words already.
			const open = [...this.kv.list<string>({ prefix: looking(turn.position) })];
			if (
				open.some(([, from]) => Date.parse(from) <= Date.parse(gone.to)) ||
				during(turn.copied) ||
				during(this.copied(turn))
			) {
				// The turn starts again. What it did stays done, without the words. A call that has no
				// answer yet is not sent again, because its request holds the words.
				const calls = turn.calls
					.filter((call) => call.sent === true || call.result !== undefined)
					.map((call) => ({
						...call,
						request: {},
						result: call.result === undefined ? "Removed. Its answer is not known." : "Removed",
						late: undefined,
					}));
				this.save({ ...turn, calls, copied: undefined });
				for (const [name] of open) {
					this.kv.delete(name);
				}
				told = true;
			}
		}
		const named = this.rows<Posted>("message:").filter(
			(m) => m.sender === self && during(m.copied),
		);
		// A session that shows nothing of it keeps its transcripts and its open turns.
		if (told || named.length > 0) {
			this.remove(named, true);
		}
	}
	private withdraw(message: string, to: Surface) {
		if (to.kind !== "tool") {
			return;
		}
		const id = `delete:${message}`;
		if (this.owed().some((row) => row.key === id)) {
			return;
		}
		this.owe({
			op: "reply",
			key: id,
			body: { key: id, to: { kind: "tool", place: to.place }, message },
		});
	}
	eraseReplies() {
		for (const row of this.rows<Posted>("message:")) {
			if (row.sender === self) {
				this.withdraw(row.nativeId, row.surface);
			}
		}
		for (const turn of this.pending()) {
			if (turn.asked && turn.calls.some((c) => c.op === "reply" && c.sent === true)) {
				this.withdraw(replyId(turn), turn.asked.surface);
			}
		}
	}
	// The rows of the database that name this message as a source go too.
	private removed({
		id,
		conversation,
		nativeId: message,
		sender,
		surface,
	}: Pick<Posted, "conversation" | "nativeId" | "sender" | "surface"> & {
		id?: string;
	}) {
		const tool = sender === self && toolOf(surface) !== undefined;
		if (tool) {
			this.withdraw(message, surface);
		}
		this.owe({
			op: "removed",
			key: JSON.stringify([this.address, "removed", conversation, message]),
			body: {
				session: this.address,
				conversation,
				message,
				...(tool ? { tool } : {}),
				...(sender === self && !tool && id !== undefined ? { receipt: id } : {}),
			},
		});
	}
	// The words of a message go. Its row stays, so the conversation keeps its order. What rests on
	// it and its place in a tool stay known: the person can still delete it, or the tool can end.
	private blank(row: Posted) {
		this.kv.put(key("message:", row.position), {
			...row,
			text: "",
			about: undefined,
			unreadFile: undefined,
			links: undefined,
			deleted: true,
			attachments: [],
			change: this.next(),
		});
	}
	private drop(turn: Turn) {
		// An answer can be on its way to a tool, or wait there, before this session has it.
		const { asked } = turn;
		if (asked && turn.calls.some((call) => call.op === "reply" && call.sent === true)) {
			this.removed({
				conversation: turn.room,
				nativeId: replyId(turn),
				sender: self,
				surface: asked.surface,
			});
		}
		// The news that it took is still to be decided.
		const end = { state: "superseded", reason: "Superseded" } as const;
		this.release(turn, end);
		this.report(turn, end, false);
		this.kv.delete(key("pending:", turn.position));
		this.kv.delete(`status:${turn.id}`);
		this.settle(turn);
	}
	private wakeUp(cause: Cause, body: Change<"wake">, at: string) {
		if (!this.room(this.standing.id)) {
			this.open(this.standing.id);
		}
		this.kv.put("woken", this.record(cause, body, at));
		this.kv.delete("parked");
		// The instance can go on by now, so this news does not wait for the next look.
		if (this.kv.get<{ paused?: string }>("retry")?.paused !== undefined) {
			this.kv.delete("retry");
		}
	}
	apply({ at, cause, body }: Pick<Envelope, "at" | "cause" | "body">, request: string): void {
		switch (body.kind) {
			case "said": {
				this.said(body, cause, at, request);
				break;
			}
			case "edited": {
				this.revise(body, cause, at, request);
				break;
			}
			case "stop": {
				this.stop(body);
				break;
			}
			case "conversation": {
				this.conversation(body);
				break;
			}
			case "mark": {
				this.mark(body, cause);
				break;
			}
			case "note": {
				this.note(body, cause);
				break;
			}
			case "receipt": {
				const call = this.kv.get<{ room: string; turn: string }>(`call:${body.key}`);
				requireState(call);
				if (this.timeline.state(call.turn)?.finishedAt === undefined) {
					// The receipt can arrive before the call that it answers has returned.
					this.kv.put(`settled:${call.turn}`, body);
				} else {
					this.timeline.settle(call.turn, this.next(), body.state);
				}
				this.record(cause, body, at);
				break;
			}
			case "wake": {
				this.wakeUp(cause, body, at);
				break;
			}
			case "erase": {
				// The session ends what it holds and answers with the counts. See `forget`.
				this.record(cause, body, at);
				break;
			}
			case "rename": {
				if (this.kv.get(`gone:${body.now}`) === true) {
					// The erasure of that person arrived first.
					this.forget(body.subject);
				} else if (this.memory.rename(body.subject, body.now)) {
					// A transcript still has the old id.
					this.reset();
				}
				this.record(cause, body, at);
				break;
			}
			case "forget": {
				this.forgetTool(body, at);
				this.record(cause, body, at);
				break;
			}
			case "unsaid": {
				// Every personal session of the workspace hears it. One of them can have the message.
				const message = this.fromTool(body);
				if (message) {
					this.remove([message], false);
				}
				break;
			}
			case "deleted": {
				this.deleteAgain(body, at);
				break;
			}
			case "uncopy": {
				this.uncopy(body);
				this.record(cause, body, at);
				break;
			}
		}
	}
	// The transcripts are a cache. Drop them, and let every open turn start again.
	reset() {
		// An answer on its way to a tool still ends in this turn, and a deletion finds it by what it used.
		const used = new Set(
			this.pending()
				.filter((turn) =>
					turn.calls.some(
						(call) => call.op === "reply" && call.sent === true && call.result === undefined,
					),
				)
				.map((turn) => `pi:uses:${turn.position}`),
		);
		// The new transcript can repeat what a call showed before a stop of the process.
		for (const { position } of this.pending()) {
			for (const [, from] of this.kv.list<string>({ prefix: looking(position) })) {
				this.took(position, { from, to: new Date().toISOString() });
			}
		}
		for (const [id] of this.kv.list({ prefix: "pi:" })) {
			if (!used.has(id)) {
				this.kv.delete(id);
			}
		}
		for (const turn of this.pending()) {
			this.restart(turn);
		}
		this.kv.put("reset", true);
	}
	private removeMessages(named: readonly Posted[], whole: boolean) {
		const direct = new Set(named.map((row) => row.position));
		// A corrected answer keeps its original position but can depend on a later message.
		const dependents = new Map<number, number[]>();
		const rows = this.rows<Posted>("message:");
		for (const row of rows) {
			for (const source of this.kv.get<number[]>(key("uses:", row.position)) ?? []) {
				const children = dependents.get(source) ?? [];
				children.push(row.position);
				dependents.set(source, children);
			}
		}
		const removed = new Set(direct);
		for (const source of removed) {
			for (const child of dependents.get(source) ?? []) {
				removed.add(child);
			}
		}
		const ids = new Set<string>();
		for (const row of rows) {
			if (!removed.has(row.position)) {
				continue;
			}
			ids.add(row.nativeId);
			if (row.turnId !== undefined) {
				ids.add(row.turnId);
				this.kv.delete(`status:${row.turnId}`);
			}
			this.blank(row);
			this.removed(row);
			if (whole || !direct.has(row.position) || row.sender === self) {
				this.kv.delete(key("message:", row.position));
				this.kv.delete(key("uses:", row.position));
			}
		}
		return { removed, ids };
	}
	private removeRoom(room: string) {
		this.timeline.forget(room);
		this.kv.delete(`read:${room}`);
		this.kv.delete(`conversation:${room}`);
		this.kv.delete(`parent:${room}`);
		for (const [name, named] of this.kv.list<string>({ prefix: "original:" })) {
			if (named === room) {
				this.kv.delete(name);
			}
		}
	}
	// Removes a conversation or one message, with every answer and note that rests on it.
	// Returns the number of notes that ended.
	redact(room: string, message?: string) {
		const named = this.messages(room).filter(
			(m) => message === undefined || m.nativeId === message,
		);
		return this.remove(named, message === undefined, message === undefined ? room : undefined);
	}
	private deleteAgain({ conversation, message }: Change<"deleted">, at: string) {
		if (message !== undefined) {
			const named = this.messages(conversation).filter(
				(m) => m.nativeId === message && m.sender !== self,
			);
			if (named.length > 0) {
				this.remove(named, false);
			}
			return;
		}
		const rooms = new Set([
			conversation,
			...this.rooms().flatMap(({ id }) =>
				this.kv.get(`parent:${id}`) === conversation ? [id] : [],
			),
		]);
		const before = (time: string) => Date.parse(time) <= Date.parse(at);
		const messages = [...rooms].flatMap((room) => this.messages(room));
		const kept = messages.filter((m) => !before(m.at));
		if (kept.length === 0) {
			this.conversation({ kind: "conversation", op: "erase", id: conversation });
			return;
		}
		// A note has no time. It stays only if it names a message that stays.
		for (const { id, sources } of this.memory.current()) {
			if (
				sources.some((from) => from.kind === "conversation" && rooms.has(from.id)) &&
				!sources.some((from) => from.kind === "message" && kept.some((m) => m.nativeId === from.id))
			) {
				this.memory.end(id, "source gone");
			}
		}
		for (const [id, entry] of this.kv.list<Entry>({ prefix: "entry:" })) {
			if ("conversation" in entry.body && rooms.has(entry.body.conversation) && before(entry.at)) {
				this.kv.delete(id);
			}
		}
		this.remove(
			messages.filter((m) => before(m.at)),
			true,
		);
	}
	// `whole` removes the rows of the named messages too. Without it a message of a person keeps
	// its place. `gone` is a conversation that ends with them.
	private remove(named: readonly Posted[], whole: boolean, gone?: string) {
		this.kv.put("epoch", this.timeline.epoch + 1);
		const { removed, ids } = this.removeMessages(named, whole);
		const rooms = new Set(named.map((m) => m.conversation));
		if (gone !== undefined) {
			rooms.add(gone);
			this.removeRoom(gone);
		}
		for (const [id, { body }] of this.kv.list<Entry>({ prefix: "entry:" })) {
			if (!("conversation" in body) || !rooms.has(body.conversation)) {
				continue;
			}
			if (
				body.conversation === gone ||
				("message" in body && body.message !== undefined && ids.has(body.message)) ||
				("turn" in body && ids.has(body.turn))
			) {
				this.kv.delete(id);
			}
		}
		const turns = new Set(named.map((m) => m.turnId));
		for (const turn of this.pending()) {
			if (
				turn.room === gone ||
				turns.has(turn.id) ||
				this.kv.get<number[]>(`pi:uses:${turn.position}`)?.some((pos) => removed.has(pos)) === true
			) {
				this.drop(turn);
			}
		}
		const lost: Ref[] = [...ids].map((id) => ({ kind: "message", id }));
		if (gone !== undefined) {
			lost.push({ kind: "conversation", id: gone });
		}
		const notes = this.memory.lost(lost);
		this.reset();
		return notes;
	}
}
