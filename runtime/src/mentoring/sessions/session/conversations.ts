import { z } from "zod";
import type { Together } from "#src/mentoring/sessions/together/contract.ts";
import type { Address, Ref } from "#src/mentoring/sessions/together/forms.ts";
import type { Java, TurnEnd, Unfinished } from "#src/reviews/workflows/contract/boundary.ts";
import type { Cause } from "#src/reviews/workflows/contract/review.ts";
import type {
	Comparison,
	Conversation,
	Copied,
	Delivery,
	Envelope,
	History,
	HistoryPage,
	Input,
	Line,
	Note,
	PlaceNews,
	Said,
	Surface,
	Told,
} from "#src/reviews/workflows/contract/session.ts";

import { Memory, refused } from "./memory.ts";
import { opens } from "./readers.ts";
import { Timeline, paused, type Link, type Posted } from "./timeline.ts";
import type { Inspection } from "./wire.ts";

export const self = "hephaestus";
export const rejected = refused;
type Change<K extends Input["kind"]> = Extract<Input, { kind: K }>;
type Gone = Pick<Told, "item" | "id">;
// What the session was told about one item. `at`: when it was told last, and each message first.
interface Known {
	at: string;
	messages: readonly (Told & { at: string })[];
	// The conversations whose transcripts can hold these words.
	rooms: readonly string[];
	// The turns that compared them a short time ago. Another try of such a turn does not ask the tool again.
	compared?: readonly { turn: string; at: number }[];
}
// The conversations that knew an item when nobody could read it again.
interface Lost {
	rooms: readonly string[];
	at: number;
}
interface Uncompared {
	item: string;
	// The transcript of this conversation holds the words. Otherwise only a note rests on them.
	here: boolean;
	told: readonly Told[];
}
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
	// Compare the revision we read with the work as it is when the model becomes available.
	waited?: true;
	// Ids of problems, plan entries and threads that the turn read. A text for a person names none.
	known: string[];
	calls: Call[];
	// A reply in flight belongs to the transcript whose readers were checked.
	transcript: number;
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
// How far a transcript has read its conversation. `since`: where its present turn began to read.
interface Reading {
	turn: string;
	since: number;
	upTo: number;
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
type Callback =
	| { op: "reply"; key: string; body: Omit<Java["reply"]["request"], "owner" | "text"> }
	| { op: "read"; key: string; body: Together["read"]["request"] }
	| { op: "removed"; key: string; body: Together["removed"]["request"] }
	| { op: "spoken"; key: string; body: Together["spoken"]["request"] }
	| { op: "ended"; key: string; body: { turn: string; end: TurnEnd; unfinished?: Unfinished } };
type PendingCallback = Callback & { n: number };
export type End = Delivery | { state: "quiet" | "stopped" | "superseded"; reason: string };
// The limits of one cause: of one question, or of the news that a session read together. They hold
// over all turns, and every stop of the process. A model that is asked this often does
// not come to an end. One answer of a slow model can take 25 minutes.
export const steps = 40;
export const longest = 3_600_000;
// So many turns for the same news may fail because a call threw. The waits between them add up to
// half an hour, so the news outlives a short failure of the provider.
export const failures = 4;
// After a release of the emergency stop, a shared session goes on within this time.
const pause = 300_000;
// A turn compares what was told about so many items. The one that was told longest ago makes room.
export const toldItems = 50;
// What one try has compared holds for the next one, in milliseconds.
const comparedFor = 60_000;
// So long a conversation hears that it lost what it knew about an item, in milliseconds.
const lostFor = 3_600_000;
const recent = (compared: Known["compared"] = []) =>
	compared.filter(({ at }) => Date.now() - at < comparedFor);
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
// The name of the transcript in which a room of questions is answered.
export const questionTranscript = (room: string) => `question:${room}`;
const locator = (surface: Extract<Said["surface"], { kind: "tool" }>, nativeId: string) =>
	JSON.stringify([surface.conversation, surface.place, nativeId]);

// The stable UUID also addresses the delivery in the tool.
export const replyId = (turn: Turn) =>
	turn.asked?.surface.kind === "tool" ? (turn.replaces ?? turn.id) : `reply:${turn.position}`;
const within = ({ from, to, items }: Copied, copied: Copied | undefined) =>
	copied !== undefined &&
	Date.parse(copied.from) <= Date.parse(to) &&
	Date.parse(copied.to) >= Date.parse(from) &&
	(items === undefined ||
		copied.items === undefined ||
		copied.items.some((item) => items.includes(item)));
// All writes run inside one storage.transactionSync. Each entry, message and turn has its own row.
export class Conversations {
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
	private callback(change: Callback) {
		const n = this.next();
		this.kv.put(key("callback:", n), { ...change, n } satisfies PendingCallback);
	}
	callbacks() {
		return this.rows<PendingCallback>("callback:");
	}
	confirmed(change: PendingCallback) {
		this.kv.delete(key("callback:", change.n));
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
		delete turn.waited;
		this.save({ ...turn, used: { ...used, steps: used.steps + 1 } });
		return true;
	}
	// A refused reservation does not spend a step. Only time with a model counts against the turn.
	wait(position: number) {
		const turn = this.turn(position);
		if (turn?.used) {
			this.save({ ...turn, used: { ...turn.used, steps: Math.max(0, turn.used.steps - 1) } });
		}
	}
	resume(since: number) {
		for (const turn of this.pending()) {
			if (turn.used) {
				this.save({
					...turn,
					waited: true,
					used: { ...turn.used, since: turn.used.since + Date.now() - since },
				});
			}
		}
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
	// A wake after the inbox request can refer to news the response does not contain.
	private claim(turn: Turn, woken: number) {
		const read = this.kv.get<number>("read") ?? 0;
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
		const cause = this.kv.get<Cause>("wakeCause") ?? { source: "event", id: "wake", at };
		const turn = this.enqueue(cause, this.standing.id, at, `wake:${woken}`);
		this.claim(turn, woken);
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
			transcript: 0,
		};
		this.timeline.start(turn, at);
		this.kv.put(key("pending:", position), turn);
		return turn;
	}
	// Whether the turn reads the inbox. The app shows its news, so a direct message leaves it there.
	reads(turn: Turn) {
		return turn.room === this.standing.id && !this.direct(turn);
	}
	begin(turn: Turn, woken: number, seen: Seen, news: Together["inbox"]["response"]["news"] = []) {
		if (this.reads(turn)) {
			this.claim(turn, woken);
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
		return this.turn(turn.position)?.transcript === turn.transcript;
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
		if (op === "reply") {
			this.kv.put(`call:${callKey}`, { turn: turn.id });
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
			// The profile is read for each request. A copy here would bring goals and the note to a direct message.
			call.result =
				call.op === "profile" && !z.object({ refused: z.string() }).safeParse(result).success
					? "Saved"
					: result;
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
	async questionRead<T>(
		call: string,
		room: string,
		fetch: () => Promise<T>,
		shows: (result: T) => {
			items?: readonly string[] | undefined;
			told?: readonly Told[] | undefined;
		},
	) {
		const marker = `pi:question:${call}`;
		const from = this.kv.get<string>(marker) ?? new Date().toISOString();
		this.kv.put(marker, from);
		try {
			const result = await fetch();
			if (this.kv.get<string>(marker) === undefined) {
				throw new Error("Source removed");
			}
			const { items: shown, told = [] } = shows(result);
			this.tell(told, room);
			if (shown?.length !== 0) {
				const name = `pi:copied:${questionTranscript(room)}`;
				this.kv.put(
					name,
					both(this.kv.get<Copied>(name), {
						from,
						to: new Date().toISOString(),
						items: shown && [...shown],
					}),
				);
			}
			return result;
		} finally {
			this.kv.delete(marker);
		}
	}
	// What a text of this transcript can rest on, with its own item if it is about one. Undefined: nobody can say.
	restsOn(transcript: string, own?: string) {
		const copied = this.kv.get<Copied>(`pi:copied:${transcript}`);
		return copied && copied.items === undefined
			? undefined
			: [...new Set([...(own === undefined ? [] : [own]), ...(copied?.items ?? [])])];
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
			const name = `pi:copied:${this.transcriptOf(turn)}`;
			this.kv.put(name, both(this.kv.get<Copied>(name), turn.copied));
		}
	}
	// What the words of this turn can hold a copy of.
	copied(turn: Turn) {
		return this.kv.get<Copied>(`pi:copied:${this.transcriptOf(turn)}`);
	}
	// The person wrote in the private chat of a tool. Whoever runs that tool can read the answer, so the turn knows
	// only what was said there.
	direct({ asked }: Turn) {
		return asked?.surface.kind === "tool" && this.address.startsWith("personal:");
	}
	// The name of the transcript that the turn works on. Direct messages have one of their own.
	transcriptOf(turn: Turn) {
		return this.direct(turn) ? `${turn.room}:tool` : turn.room;
	}
	// The messages of its conversation that this turn may know.
	visible(turn: Turn) {
		const direct = this.direct(turn);
		return this.messages(turn.room).filter((m) => !direct || m.surface.kind === "tool");
	}
	// What a transcript that goes on has not heard: the direct messages since its last turn. The same turn hears the
	// same again. The transcript of the direct messages misses nothing that it may know.
	unheard(turn: Turn) {
		const since = this.reading(turn)?.since;
		return since === undefined || this.direct(turn)
			? []
			: this.messages(turn.room).filter((m) => m.surface.kind === "tool" && m.position > since);
	}
	private reading(turn: Turn) {
		const last = this.kv.get<Reading>(`pi:reading:${this.transcriptOf(turn)}`);
		return last && { ...last, since: last.turn === turn.id ? last.since : last.upTo };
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
	// A personal session holds a plan entry only while it speaks. Java learns the end from the callback.
	// Without a text the answer never came.
	private settle(turn: Turn, text?: string, receipt?: string) {
		const outcome =
			text === undefined
				? { outcome: "free" as const }
				: { outcome: "said" as const, text, ...(receipt === undefined ? {} : { receipt }) };
		const proactive =
			receipt !== undefined &&
			turn.asked === undefined &&
			turn.woke > 0 &&
			this.address.startsWith("personal:");
		for (const call of turn.calls) {
			if (call.op === "take" && call.item !== undefined) {
				const startMessage =
					proactive && z.object({ ok: z.literal(true) }).safeParse(call.result).success;
				this.callback({
					op: "spoken",
					key: `${call.key}/${outcome.outcome}`,
					body: {
						item: call.item,
						personal: this.address,
						token: call.key,
						...outcome,
						...(startMessage ? { startMessage: true as const } : {}),
					},
				});
			}
		}
	}
	finish({ position }: Turn, end: End, text?: string, links?: Link[]) {
		// The stored turn knows every call that it made. The caller's copy can be older.
		const turn = this.turn(position);
		if (!turn) {
			return;
		}
		this.kv.delete(key("pending:", position));
		this.kv.delete(`pi:said:${position}`);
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
				this.callback({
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
	}
	// `over`: no turn reads this news again by itself, so the plan says why nothing was decided.
	private report({ id, seen }: Turn, end: End, over: boolean) {
		const stopped = end.state === "stopped" || end.state === "superseded";
		const reason = "reason" in end ? end.reason : end.state;
		const missed = reason === limits.steps || reason === limits.time ? "limited" : "failed";
		const stands = end.state === "confirmed" || end.state === "pending" || end.state === "quiet";
		const outcome = stands ? "decided" : missed;
		this.callback({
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
		const settled = this.kv.get<Change<"receipt">>(`settled:${turn.id}`);
		if (settled) {
			this.kv.delete(`settled:${turn.id}`);
			this.timeline.settle(turn.id, this.next(), settled.state);
		}
		return end.state === "confirmed" && end.nativeId === copy && turn.asked?.surface.kind !== "tool"
			? entry
			: undefined;
	}
	// What an answer rests on: its question and what the model could read. A transcript that
	// goes on holds everything before it, and the answer before this one already rests on that.
	rests(turn: Turn, given: readonly Posted[], fresh: boolean) {
		const room = this.visible(turn);
		const direct = this.direct(turn);
		const last = room.findLast(
			(m) => m.sender === self && (direct || m.surface.kind === "app") && m.turnId !== turn.id,
		);
		// A direct message can arrive while the turn of that answer runs.
		const from = room.findIndex(
			(m) => m === last || (last !== undefined && m.turnId === last.turnId),
		);
		this.observe(turn, [
			...given,
			...(fresh ? [] : room.slice(Math.max(0, from))),
			...room.filter((m) => m.turnId === turn.id),
		]);
		this.kv.put(`pi:reading:${this.transcriptOf(turn)}`, {
			turn: turn.id,
			since: this.reading(turn)?.since ?? 0,
			upTo: turn.position,
		} satisfies Reading);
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
	// A conversation finds only what all its readers may open, regardless of where the person wrote.
	history(query: History, from: Conversation, direct = false): HistoryPage {
		const permitted = this.rooms().filter((r) => opens(from.readers, r.readers) === "yes");
		const requested = query.op === "messages" ? [query.conversation] : query.conversations;
		const scope = permitted.filter((r) => !requested || requested.includes(r.id)).map((r) => r.id);
		const shown = (m: Posted) =>
			scope.includes(m.conversation) && (!direct || m.surface.kind === "tool");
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
			case "activity": {
				return this.timeline.activity(q.after);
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
		// Only the app can attach a reference to the current page.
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
		this.kv.delete(`nameless:${subject}`);
		this.rewrite(subject);
		const named = this.rows<Posted>("message:").filter((m) => m.sender === subject);
		const notes = this.memory.forget(subject) + this.remove(named, true);
		const cause = this.kv.get<Cause>("wakeCause");
		if (cause && actor(cause) === subject) {
			this.kv.delete("wakeCause");
		}
		return { notes, messages: named.length };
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
		const told = this.lose(gone);
		const named = this.rows<Posted>("message:").filter(
			(m) => m.sender === self && within(gone, m.copied),
		);
		// A session that shows nothing of it keeps its transcripts and its open turns.
		if (told || named.length > 0) {
			this.remove(named, true);
		}
	}
	// Something shows these messages to a transcript now. The words that were told first stay: a transcript
	// holds them also after it heard the new ones.
	tell(told: readonly Told[], room: string) {
		const at = new Date().toISOString();
		const safe = told.map(({ who, ...one }) =>
			who === undefined || this.erased(who) ? one : { ...one, who },
		);
		for (const [item, messages] of Map.groupBy(safe, (one) => one.item)) {
			this.found(item, room);
			const name = `told:${item}`;
			const known = this.kv.get<Known>(name);
			const before = known?.messages ?? [];
			const added = messages.filter(
				({ id, size }) => !before.some((one) => one.id === id && one.size === size),
			);
			this.kv.put(name, {
				...known,
				at,
				messages: [...before, ...added.map((one) => ({ ...one, at }))],
				rooms: [...new Set([...(known?.rooms ?? []), room])],
			} satisfies Known);
		}
	}
	// The items that a note rests on. Undefined: all of them.
	private get noted() {
		const copied = this.memory.current().flatMap((note) => (note.copied ? [note.copied] : []));
		return copied.some(({ items }) => items === undefined)
			? undefined
			: new Set(copied.flatMap(({ items }) => items ?? []));
	}
	// What this turn uses and has not compared with the tools. The item where somebody asked comes first, then the
	// others of this conversation.
	uncompared(turn: string, room: string, notes: boolean, own?: string): Uncompared[] {
		const { noted } = this;
		return [...this.kv.list<Known>({ prefix: "told:" })]
			.flatMap(([name, { messages, rooms, compared }]) => {
				const item = name.slice(5);
				const here = rooms.includes(room);
				const used = here || (notes && (noted === undefined || noted.has(item)));
				const done = recent(compared).some((one) => one.turn === turn);
				return used && !done && messages.length > 0
					? [
							{
								item,
								here,
								told: messages.map(({ id, words, size }) => ({
									item,
									id,
									words,
									...(size === undefined ? {} : { size }),
								})),
							},
						]
					: [];
			})
			.toSorted(
				(one, other) =>
					Number(other.item === own) - Number(one.item === own) ||
					Number(other.here) - Number(one.here),
			);
	}
	// What was told and is not so any more. No turn starts until it is gone from every transcript.
	stale() {
		return this.kv.get<Gone[]>("stale");
	}
	compared(turn: string, { gone, compared }: Pick<Comparison, "gone" | "compared">) {
		for (const item of compared) {
			const known = this.kv.get<Known>(`told:${item}`);
			if (known) {
				this.kv.put(`told:${item}`, {
					...known,
					compared: [
						...recent(known.compared).filter((one) => one.turn !== turn),
						{ turn, at: Date.now() },
					],
				} satisfies Known);
			}
		}
		const oldest = [...this.kv.list<Known>({ prefix: "told:" })]
			.toSorted(([, one], [, other]) => Date.parse(other.at) - Date.parse(one.at))
			.slice(toldItems)
			.flatMap(([, { messages }]) => messages);
		const stale = [...gone, ...oldest].map(({ item, id }) => ({ item, id }));
		if (stale.length > 0) {
			this.kv.put("stale", stale);
		}
	}
	// Nobody could say in time whether these words still stand. The transcripts go and are told again. A note cannot be
	// told again, so this turn only leaves it out. `denied`: the items whose loss
	// needs no word, such as one that nobody may read any more.
	unsure(left: readonly Uncompared[], notes: boolean, denied: ReadonlySet<string> = new Set()) {
		if (left.some(({ here }) => here)) {
			this.kv.put("stale", this.stale() ?? []);
		}
		for (const { item, here } of left) {
			if (here && !denied.has(item)) {
				const rooms = this.kv.get<Known>(`told:${item}`)?.rooms ?? [];
				const before = this.kv.get<Lost>(`lost:${item}`)?.rooms ?? [];
				this.kv.put(`lost:${item}`, {
					rooms: [...new Set([...before, ...rooms])],
					at: Date.now(),
				} satisfies Lost);
			}
		}
		if (notes) {
			this.kv.put(
				"unsure",
				left.map(({ item }) => item),
			);
		}
	}
	// The items that this conversation knew, and that could not be read again since.
	lost(room: string) {
		return [...this.kv.list<Lost>({ prefix: "lost:" })].flatMap(([name, { rooms, at }]) => {
			if (Date.now() - at >= lostFor) {
				this.kv.delete(name);
				return [];
			}
			return rooms.includes(room) ? [name.slice(5)] : [];
		});
	}
	private found(item: string, room: string) {
		const lost = this.kv.get<Lost>(`lost:${item}`);
		if (lost) {
			this.kv.put(`lost:${item}`, {
				...lost,
				rooms: lost.rooms.filter((one) => one !== room),
			} satisfies Lost);
		}
	}
	sure({ copied }: Pick<Note, "copied">) {
		const unsure = this.kv.get<string[]>("unsure") ?? [];
		return (
			copied === undefined ||
			(copied.items === undefined
				? unsure.length === 0
				: !copied.items.some((item) => unsure.includes(item)))
		);
	}
	private erased(subject: string) {
		return this.kv.get(`gone:${subject}`) === true;
	}
	// A person without a name keeps one number. Nobody else ever gets it, also after an erasure. News that was
	// read before an erasure can still name the person. Then the number is for this news only.
	private number(who: string) {
		const name = `nameless:${who}`;
		const known = this.kv.get<number>(name);
		if (known !== undefined) {
			return known;
		}
		const next = (this.kv.get<number>("namelessLast") ?? 0) + 1;
		this.kv.put("namelessLast", next);
		if (!this.erased(who)) {
			this.kv.put(name, next);
		}
		return next;
	}
	private rename(event: Change<"rename">) {
		if (this.erased(event.now)) {
			// The erasure of that person arrived first.
			this.forget(event.subject);
			return;
		}
		const renumbered = this.renumber(event);
		// A transcript still has the old id, or two numbers for one person.
		if (this.memory.rename(event.subject, event.now) || renumbered) {
			this.reset();
		}
	}
	// Somebody took over this account. If both had a number, the one of the person stays.
	private renumber({ subject, now }: Change<"rename">) {
		// News on its way still names the old account. It is read again.
		for (const [name] of this.kv.list({ prefix: "pi:question:" })) {
			this.kv.delete(name);
		}
		this.rewrite(subject, now);
		const old = this.kv.get<number>(`nameless:${subject}`);
		if (old === undefined) {
			return false;
		}
		this.kv.delete(`nameless:${subject}`);
		if (this.kv.get(`nameless:${now}`) !== undefined) {
			return true;
		}
		this.kv.put(`nameless:${now}`, old);
		return false;
	}
	// The person of these messages is `now`, or nobody.
	private rewrite(subject: string, now?: string) {
		for (const [name, known] of this.kv.list<Known>({ prefix: "told:" })) {
			if (known.messages.some(({ who }) => who === subject)) {
				this.kv.put(name, {
					...known,
					messages: known.messages.map(({ who, ...one }) => {
						const person = who === subject ? now : who;
						return person === undefined ? one : { ...one, who: person };
					}),
				} satisfies Known);
			}
		}
	}
	named(news: PlaceNews): PlaceNews {
		if (news.state !== "read") {
			return news;
		}
		const numbers = new Map<string, number>();
		const person = (who: string) => {
			const number = numbers.get(who) ?? this.number(who);
			numbers.set(who, number);
			return `Person ${String(number)}`;
		};
		const line = ({ by, who, at, text }: Line): Line => {
			const name = by ?? (who === undefined ? undefined : person(who));
			return { ...(name === undefined ? {} : { by: name }), at, text };
		};
		return {
			...news,
			here: news.here.map(line),
			top: news.top.map(line),
			others: news.others.map((other) => ({
				...other,
				first: line(other.first),
				last: line(other.last),
			})),
		};
	}
	renew() {
		const stale = this.stale();
		if (stale) {
			this.kv.delete("stale");
			this.untell(stale);
		}
	}
	// A tool reported that somebody deleted this message. Its words end at once, also those of a turn that runs.
	deleted(item: string, id: string) {
		const reading = [
			...this.kv.list({ prefix: "pi:question:" }),
			...this.kv.list({ prefix: "pi:looking:" }),
		];
		if (
			reading.length > 0 ||
			this.kv.get<Known>(`told:${item}`)?.messages.some((one) => one.id === id) === true
		) {
			this.untell([{ item, id }]);
		}
	}
	// The old words can be anywhere in a transcript, also in a thought. So the transcripts go, with every note that was
	// written after these words were told. What Hephaestus said stays, as the reply of a person would.
	private untell(gone: readonly Gone[]) {
		const to = new Date().toISOString();
		const writers = new Set<string>();
		for (const [item, ids] of Map.groupBy(gone, (one) => one.item)) {
			const messages = this.kv.get<Known>(`told:${item}`)?.messages ?? [];
			const named = messages.filter((one) => ids.some(({ id }) => id === one.id));
			const from = named.map(({ at }) => at).toSorted()[0] ?? to;
			this.lose({ from, to, items: [item] });
			for (const { who } of named) {
				if (who !== undefined) {
					writers.add(who);
				}
			}
			this.kv.put(`told:${item}`, {
				at: to,
				messages: messages.filter((one) => !named.includes(one)),
				rooms: [],
			} satisfies Known);
		}
		// No erasure names a writer without an account. Their number goes with the last message that was told.
		const left = this.rows<Known>("told:").flatMap(({ messages }) => messages);
		for (const who of writers) {
			if (who.startsWith("writer:") && !left.some((one) => one.who === who)) {
				this.kv.delete(`nameless:${who}`);
			}
		}
		this.reset();
		// Only a note can still rest on other messages.
		const { noted } = this;
		for (const [name, known] of this.kv.list<Known>({ prefix: "told:" })) {
			if (known.messages.length === 0 || (noted && !noted.has(name.slice(5)))) {
				this.kv.delete(name);
			} else {
				this.kv.put(name, { ...known, rooms: [] } satisfies Known);
			}
		}
	}
	// Ends the notes and the copies in open turns. Returns whether anything can have held the source.
	private lose(gone: Copied) {
		const during = (copied: Copied | undefined) => within(gone, copied);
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
		return told;
	}
	private withdraw(message: string, to: Surface) {
		if (to.kind !== "tool") {
			return;
		}
		const id = `delete:${message}`;
		if (this.callbacks().some((row) => row.key === id)) {
			return;
		}
		this.callback({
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
		const tool = sender === self && surface.kind === "tool";
		if (tool) {
			this.withdraw(message, surface);
		}
		this.callback({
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
	private wakeUp(cause: Cause) {
		if (!this.room(this.standing.id)) {
			this.open(this.standing.id);
		}
		this.kv.put("woken", this.next());
		this.kv.put("wakeCause", cause);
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
				const call = this.kv.get<{ turn: string }>(`call:${body.key}`);
				requireState(call);
				if (this.timeline.state(call.turn)?.finishedAt === undefined) {
					// The receipt can arrive before the call that it answers has returned.
					this.kv.put(`settled:${call.turn}`, body);
				} else {
					this.timeline.settle(call.turn, this.next(), body.state);
				}
				break;
			}
			case "wake": {
				// A note only ends copies, and that happened before.
				if (body.effect !== "NOTE") {
					this.wakeUp(cause);
				}
				break;
			}
			case "erase": {
				// The session ends what it holds and answers with the counts. See `forget`.
				break;
			}
			case "rename": {
				this.rename(body);
				break;
			}
			case "forget": {
				this.forgetTool(body, at);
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
			this.kv.put(key("pending:", turn.position), { ...turn, transcript: turn.transcript + 1 });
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
		if (gone !== undefined) {
			this.removeRoom(gone);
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
