import assert from "node:assert/strict";
import test, { mock } from "node:test";
import { z } from "zod";

import {
	failures,
	Conversations,
	longest,
	toldItems,
	steps,
	undecided,
	replyId,
	type End,
	type Turn,
} from "#src/mentoring/sessions/session/conversations.ts";
import { Memory } from "#src/mentoring/sessions/session/memory.ts";
import { opens } from "#src/mentoring/sessions/session/readers.ts";
import { unsaidNow, type Desk } from "#src/mentoring/sessions/session/tools.ts";
import type { Readers } from "#src/mentoring/sessions/together/forms.ts";
import type { Envelope, Note, Surface } from "#src/reviews/workflows/contract/session.ts";

// The store of a session, in memory. It keeps copies and lists in the order of the keys.
function store() {
	const rows = new Map<string, unknown>();
	const kv = {
		get: (key: string) => structuredClone(rows.get(key)),
		put: (key: string, value: unknown) => {
			rows.set(key, structuredClone(value));
		},
		delete: (key: string) => rows.delete(key),
		list: ({ prefix = "" }: { prefix?: string } = {}) =>
			[...rows]
				.filter(([key]) => key.startsWith(prefix))
				.toSorted(([a], [b]) => (a < b ? -1 : 1))
				.map(([key, value]) => [key, structuredClone(value)]),
	};
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- the conversations uses only these four calls
	return kv as unknown as SyncKvStorage;
}
const item: Readers = { item: "pr1" };
const maya: Readers = { people: ["7"] };
const both: Readers = { people: ["7", "8"] };

await test("a circle opens only what all its readers may open", () => {
	assert.equal(opens(maya, both), "yes");
	assert.equal(opens(both, maya), "no");
	assert.equal(opens(item, item), "yes");
	assert.equal(opens(item, maya), "no");
	assert.equal(opens(maya, item), "ask");
});
await test("a note without a clear answer about its readers is left out", async () => {
	const memory = new Memory(store());
	const write = (id: string, readers: Readers) =>
		memory.write({ id, text: id, sources: [], about: [], readers, by: "session" }, null);
	write("private", maya);
	write("shared", both);
	write("work", item);
	const ids = async (circle: Readers, answer: boolean[]) => {
		const notes: readonly Note[] = await memory.select(circle, async () => answer);
		return notes.map((note) => note.id);
	};
	assert.deepEqual(await ids(both, [false]), ["shared"]);
	assert.deepEqual(await ids(both, []), ["shared"]);
	assert.deepEqual(await ids(maya, [true]), ["private", "shared", "work"]);
});

const standing = { id: "main", readers: maya, members: ["7"], state: "open" } as const;
const wake = (conversations: Conversations) => {
	conversations.apply(
		{
			at: new Date().toISOString(),
			cause: { source: "event", id: "n", root: "n", at: "2026-12-30T00:00:00Z" },
			body: { kind: "wake", cause: "n", effect: "WAKE" },
		},
		"n",
	);
};
await test("the limits of a turn survive a stop of the process", () => {
	mock.timers.enable({ apis: ["Date"], now: Date.parse("2026-12-30T00:00:00Z") });
	try {
		const ended = (kv: SyncKvStorage) => {
			const conversations = new Conversations(kv, "shared:pr1", standing);
			const { position = 0 } = conversations.pending()[0] ?? {};
			const goesOn = conversations.step(position);
			return goesOn ? undefined : conversations.timeline.activity(0).at(-1)?.reason;
		};
		for (const { every, reason, count } of [
			{ every: 1, reason: "The turn used too many steps.", count: steps },
			{ every: longest / 10, reason: "The turn took too long.", count: 10 },
		]) {
			const kv = store();
			const conversations = new Conversations(kv, "shared:pr1", standing);
			wake(conversations);
			const turn = conversations.wake();
			assert.ok(turn);
			conversations.begin(turn, conversations.woken, { items: [] });
			for (let n = 1; n <= count; n += 1) {
				// Each request sees a new conversations over the same store, as after a stop of the process.
				assert.equal(ended(kv), undefined, `step ${String(n)}`);
				mock.timers.tick(every);
			}
			assert.equal(ended(kv), reason);
			assert.equal(conversations.pending().length, 0);
			assert.deepEqual(
				conversations.callbacks().map(({ body }) => body),
				[{ turn: turn.id, end: "limited", unfinished: { reason, items: [] } }],
			);
			assert.equal(conversations.unread, false, "only new news starts another turn");
		}
	} finally {
		mock.timers.reset();
	}
});
// A session whose turns all fail because a call threw. Each access sees a new conversations, as after a stop.
function thrower(address: "shared:pr1" | "personal:17/7", requests: number) {
	const kv = store();
	const open = () => new Conversations(kv, address, standing);
	let asked = 0;
	let turns = 0;
	const run = () => {
		for (;;) {
			const turn = open().wake(open().retryAt);
			if (!turn) {
				return { asked, turns };
			}
			turns += 1;
			open().begin(turn, open().woken, { items: [{ item: "pr1", n: 1 }] });
			for (let n = 0; n < requests && open().step(turn.position); n += 1) {
				asked += 1;
			}
			open().finish(turn, { state: "failed", reason: "It threw" });
			mock.timers.setTime(Math.max(Date.now(), open().retryAt));
			assert.ok(turns < 10, "it comes to an end");
		}
	};
	return { open, run };
}
await test("news whose turns all fail has one count of requests and ends", () => {
	mock.timers.enable({ apis: ["Date"], now: Date.parse("2026-12-30T00:00:00Z") });
	try {
		for (const { requests, asked, turns } of [
			{ requests: 1, asked: failures, turns: failures },
			// The fifth turn would be the first over the limit of turns. The requests end before.
			{ requests: 15, asked: steps, turns: 3 },
		]) {
			const { open, run } = thrower("shared:pr1", requests);
			wake(open());
			assert.deepEqual(run(), { asked, turns });
			assert.equal(open().unread, false);
			const reported = open()
				.callbacks()
				.flatMap(({ body }) => ("end" in body && body.unfinished ? [body.unfinished] : []));
			assert.deepEqual(reported, [
				{
					reason: requests === 1 ? "It threw" : "The turn used too many steps.",
					items: ["pr1"],
				},
			]);
			wake(open());
			const next = open().wake();
			assert.ok(next && open().step(next.position), "new news has a count of its own");
		}
	} finally {
		mock.timers.reset();
	}
});
await test("news that arrives during a turn does not start the count of that turn again", () => {
	const conversations = new Conversations(store(), "shared:pr1", standing);
	wake(conversations);
	const turn = conversations.wake();
	assert.ok(turn);
	conversations.begin(turn, conversations.woken, { items: [] });
	for (let n = 1; n <= steps; n += 1) {
		assert.ok(conversations.step(turn.position));
		if (n === 20) {
			wake(conversations);
			conversations.begin(conversations.turn(turn.position) ?? turn, conversations.woken, {
				items: [],
			});
		}
	}
	assert.equal(conversations.step(turn.position), false);
	assert.equal(conversations.unread, true, "the later news is not read with it");
	const next = conversations.wake();
	assert.ok(next && conversations.step(next.position), "and it has its own count");
});
await test("a stopped or replaced turn releases its reads without reporting a failure", () => {
	for (const state of ["stopped", "superseded"] as const) {
		const conversations = new Conversations(store(), "shared:pr1", standing);
		wake(conversations);
		const turn = conversations.wake();
		assert.ok(turn);
		conversations.begin(turn, conversations.woken, { items: [] });
		conversations.finish(turn, { state, reason: "Interrupted" });
		assert.deepEqual(
			conversations.callbacks().map(({ body }) => body),
			[{ turn: turn.id, end: "stopped" }],
		);
	}
});
await test("a turn that decided nothing ends its news, and an emergency stop costs nothing", () => {
	mock.timers.enable({ apis: ["Date"], now: Date.parse("2026-12-30T00:00:00Z") });
	try {
		const conversations = new Conversations(store(), "shared:pr1", standing);
		wake(conversations);
		const start = () => {
			const turn = conversations.wake();
			assert.ok(turn);
			conversations.begin(turn, conversations.woken, { items: [] });
			return turn;
		};
		for (let n = 0; n < steps + 5; n += 1) {
			const turn = start();
			assert.ok(conversations.step(turn.position));
			conversations.pause(turn);
			assert.equal(conversations.wake(), undefined);
			mock.timers.tick(300_000);
		}
		conversations.finish(start(), { state: "failed", reason: undecided });
		assert.equal(conversations.unread, false);
	} finally {
		mock.timers.reset();
	}
});
await test("a claimed account is the person, and an erasure that arrived first wins", () => {
	const conversations = new Conversations(store(), "shared:pr1", {
		...standing,
		readers: item,
		members: [],
	});
	const note = (id: string, about: string[], by = "session", readers: Readers = item) =>
		conversations.memory.write({ id, text: id, sources: [], about, readers, by }, null);
	note("both", ["tool:80", "8"]);
	note("own", ["9"], "tool:80", { people: ["tool:80", "9"] });
	const claim = (subject: string, now: string) =>
		conversations.apply(
			{
				at: "2026-12-30T00:00:00Z",
				cause: { source: "event", id: subject, at: "2026-12-30T00:00:00Z" },
				body: { kind: "rename", subject, now },
			},
			subject,
		);
	claim("tool:80", "8");
	assert.deepEqual(
		conversations.memory.current().map(({ about, by, readers }) => [about, by, readers]),
		[
			[["8"], "session", item],
			[["9"], "8", { people: ["8", "9"] }],
		],
	);
	assert.equal(conversations.forget("8").notes, 2);
	note("late", ["tool:81"]);
	claim("tool:81", "8");
	assert.deepEqual(conversations.memory.current(), []);
});
function takenAnswer(surface: Surface, delivery: (nativeId: string) => End) {
	const kv = store();
	const personal = "personal:17/7";
	const conversations = new Conversations(kv, personal, standing);
	const at = new Date().toISOString();
	const cause = { source: "person", id: "7", at } as const;
	const message = {
		conversation: "main",
		surface,
		sender: "7",
		nativeId: "asked",
		revision: "1",
		at,
		text: "Why?",
		attachments: [],
	};
	conversations.apply({ at, cause, body: { kind: "said", message } }, "asked");
	const [turn] = conversations.pending();
	assert.ok(turn);
	conversations.call(turn, "take", "first", {}, "pr1");
	conversations.call(turn, "take", "second", {}, "pr2");
	conversations.finish(turn, delivery(replyId(turn)), "Try the change.");
	const reopened = new Conversations(kv, personal, standing);
	const spoken = reopened.callbacks().flatMap((row) => (row.op === "spoken" ? [row.body] : []));
	assert.equal(spoken.length, 2);
	return { reopened, spoken, nativeId: replyId(turn) };
}
const app = { kind: "app" } as const;
const confirmed = (nativeId: string) => ({ state: "confirmed", nativeId }) as const;
await test("only a confirmed app answer identifies its transcript entry on spoken and removal", () => {
	const { reopened, spoken, nativeId } = takenAnswer(app, confirmed);
	const answer = reopened.messages("main").find((row) => row.nativeId === nativeId);
	assert.ok(answer);
	assert.ok(spoken.every((body) => !("startMessage" in body)));
	assert.deepEqual(
		spoken.map((row) => ("receipt" in row ? row.receipt : undefined)),
		[answer.id, answer.id],
	);
	assert.match(
		JSON.stringify(reopened.inspect({ op: "timeline", section: "entry", id: answer.id })),
		/Try the change/u,
	);
	reopened.redact("main", nativeId);
	assert.equal(reopened.inspect({ op: "timeline", section: "entry", id: answer.id }), null);
	assert.deepEqual(
		reopened.callbacks().flatMap((row) => (row.op === "removed" ? [row.body] : [])),
		[{ session: "personal:17/7", conversation: "main", message: nativeId, receipt: answer.id }],
	);
	for (const attempt of [
		takenAnswer(app, () => confirmed("other")),
		takenAnswer(app, () => ({ state: "pending", reason: "waiting" })),
		takenAnswer(app, () => ({ state: "failed", reason: "failed" })),
		takenAnswer(
			{ kind: "tool", place: crypto.randomUUID(), conversation: crypto.randomUUID() },
			confirmed,
		),
	]) {
		for (const body of attempt.spoken) {
			assert.ok(!("receipt" in body));
		}
	}
});
await test("only confirmed private feedback without a question can start a direct message", () => {
	for (const state of ["confirmed", "pending", "failed"] as const) {
		const kv = store();
		const personal = "personal:17/7";
		const conversations = new Conversations(kv, personal, standing);
		wake(conversations);
		const turn = conversations.wake();
		assert.ok(turn);
		conversations.call(turn, "take", "first", {}, "pr1");
		conversations.answer(turn, "first", { ok: true });
		conversations.call(turn, "take", "denied", {}, "pr2");
		conversations.answer(turn, "denied", { ok: false });
		conversations.finish(
			turn,
			state === "confirmed" ? confirmed(replyId(turn)) : { state, reason: "Not confirmed" },
			"Try the change.",
		);
		const reopened = new Conversations(kv, personal, standing);
		const sent = reopened
			.callbacks()
			.flatMap((row) => (row.op === "spoken" && "startMessage" in row.body ? [row.body] : []));
		if (state === "confirmed") {
			assert.deepEqual(sent, [
				{
					item: "pr1",
					personal,
					token: "first",
					outcome: "said",
					text: "Try the change.",
					receipt: reopened.messages("main")[0]?.id,
					startMessage: true,
				},
			]);
		} else {
			assert.deepEqual(sent, []);
		}
	}
});
await test("a failed turn gives back what it holds", () => {
	const conversations = new Conversations(store(), "personal:17/7", standing);
	wake(conversations);
	const turn = conversations.wake();
	assert.ok(turn);
	conversations.begin(turn, conversations.woken, { items: [{ item: "pr1", n: 1 }] });
	const held = conversations.turn(turn.position);
	assert.ok(held);
	conversations.call(held, "take", "token", { entries: ["e"] }, "pr1");
	assert.equal(conversations.unread, false, "the open turn holds the wake");
	// The caller's copy is from before the call. The plan entry is given back anyway.
	conversations.finish(turn, { state: "failed", reason: "It threw" });
	assert.equal(conversations.pending().length, 0);
	assert.deepEqual(
		conversations.callbacks().map(({ op, body }) => [op, "end" in body ? body.end : undefined]),
		[
			["spoken", undefined],
			["ended", "failed"],
		],
		"what it read is not marked as read",
	);
	assert.equal(conversations.unread, true, "the wake is not lost");
	assert.equal(conversations.wake(), undefined, "the next turn waits");
	assert.ok(conversations.wake(conversations.retryAt), "and starts when its time comes");
});
await test("erasing an old message takes the later answers that depend on it", () => {
	const surface = {
		kind: "tool",
		place: crypto.randomUUID(),
		conversation: crypto.randomUUID(),
	} as const;
	const now = "2026-01-02T00:00:00Z";
	const owner = { source: "person", id: "7", at: now } as const;
	const system = { source: "event", id: "e", at: now } as const;
	const place = { surface, nativeId: "ts-1" };
	const erasures: Pick<Envelope, "cause" | "body">[] = [
		{ cause: owner, body: { kind: "edited", ...place, revision: "deleted", text: null } },
		{ cause: owner, body: { kind: "mark", conversation: "main", message: "ts-1", op: "erase" } },
		{ cause: system, body: { kind: "unsaid", ...place } },
		{ cause: system, body: { kind: "forget", connection: surface.conversation } },
	];
	for (const { cause, body } of erasures) {
		const conversations = new Conversations(store(), "personal:17/7", standing);
		const said = (nativeId: string, sender: string, at: string, uses?: number[]) => {
			const words = { nativeId, sender, at, text: `Words of ${nativeId}` };
			conversations.post(
				{ conversation: "main", surface, revision: "1", attachments: [], ...words },
				uses,
			);
			return conversations.position;
		};
		const question = said("ts-1", "7", "2020-01-01T00:00:00Z");
		const first = said("reply:1", "hephaestus", "2020-01-01T00:00:01Z", [question]);
		said("reply:2", "hephaestus", "2022-01-01T00:00:00Z", [first]);
		said("ts-9", "7", "2027-01-01T00:00:00Z");
		const words = () =>
			conversations.messages("main").flatMap(({ text }) => (text === "" ? [] : [text]));
		assert.deepEqual(words(), [
			"Words of ts-1",
			"Words of reply:1",
			"Words of reply:2",
			"Words of ts-9",
		]);
		conversations.apply({ at: now, cause, body }, "erase");
		assert.deepEqual(words(), ["Words of ts-9"], body.kind);
	}
});
await test("a deletion that a restore undid is done again, up to its time", () => {
	const at = "2026-01-02T00:00:00Z";
	const cause = { source: "event", id: "e", at } as const;
	const left = (body: Extract<Envelope["body"], { kind: "deleted" }>) => {
		const conversations = new Conversations(store(), "personal:17/7", standing);
		const said = (nativeId: string, sender: string, time: string, uses?: number[]) => {
			conversations.post(
				{
					conversation: "main",
					surface: { kind: "app" },
					revision: "1",
					attachments: [],
					nativeId,
					sender,
					at: time,
					text: nativeId,
				},
				uses,
			);
			return conversations.position;
		};
		const question = said("one", "7", "2026-01-01T00:00:00Z");
		said("answer", "hephaestus", "2026-01-01T00:00:01.5Z", [question]);
		said("two", "7", "2026-01-01T00:00:02Z");
		said("later", "7", "2026-01-03T00:00:00Z");
		conversations.apply({ at, cause, body }, "again");
		conversations.apply({ at, cause, body }, "again");
		return conversations.messages("main").flatMap(({ text }) => (text === "" ? [] : [text]));
	};
	assert.deepEqual(left({ kind: "deleted", conversation: "main", message: "one" }), [
		"two",
		"later",
	]);
	assert.deepEqual(left({ kind: "deleted", conversation: "main" }), ["later"]);
	// Only the person's own words were theirs to delete.
	assert.equal(left({ kind: "deleted", conversation: "main", message: "answer" }).length, 4);
	assert.equal(left({ kind: "deleted", conversation: "other" }).length, 4);
});
const from = (kind: "conversation" | "message", id: string) => ({ kind, id });
await test("a conversation that is deleted again takes the notes that rest on it", () => {
	const at = "2026-01-02T00:00:00Z";
	const cause = { source: "event", id: "e", at } as const;
	const left = (times: Record<string, string>) => {
		const conversations = new Conversations(store(), "personal:17/7", standing);
		conversations.open("main");
		for (const [nativeId, time] of Object.entries(times)) {
			conversations.post({
				conversation: "main",
				surface: { kind: "app" },
				revision: "1",
				attachments: [],
				nativeId,
				sender: "7",
				at: time,
				text: nativeId,
			});
		}
		const note = (id: string, ...sources: Note["sources"]) =>
			conversations.memory.write(
				{ id, text: id, sources, about: [], readers: standing.readers, by: "session" },
				null,
			);
		// A turn that nobody asked for names only the conversation.
		note("news", from("conversation", "main"));
		note("early", from("conversation", "main"), from("message", "one"));
		note("late", from("conversation", "main"), from("message", "later"));
		note("elsewhere", from("conversation", "other"));
		conversations.apply({ at, cause, body: { kind: "deleted", conversation: "main" } }, "again");
		return conversations.memory.current().map(({ id }) => id);
	};
	const one = "2026-01-01T00:00:00Z";
	assert.deepEqual(left({ one, later: "2026-01-03T00:00:00Z" }), ["elsewhere", "late"]);
	assert.deepEqual(left({}), ["elsewhere"]);
});
await test("each failure in a row waits longer, and a decision ends it", () => {
	const conversations = new Conversations(store(), "shared:pr1", {
		...standing,
		readers: item,
		members: [],
	});
	wake(conversations);
	const next = () => {
		const turn = conversations.wake(conversations.retryAt + 1);
		assert.ok(turn);
		conversations.begin(turn, conversations.woken, { items: [] });
		return turn;
	};
	const waits = Array.from({ length: failures - 1 }, () => {
		conversations.finish(next(), { state: "failed", reason: "No model" });
		return Math.round((conversations.retryAt - Date.now()) / 1000);
	});
	assert.deepEqual(waits, [60, 300, 1500]);
	conversations.finish(next(), { state: "quiet", reason: "Nothing to say" });
	assert.equal(conversations.retryAt, 0);
	assert.equal(conversations.unread, false);
});
const point = (problem: string, blocked?: string) => ({
	key: `${problem}|7|work`,
	problem,
	person: "7",
	place: "work",
	state: "planned",
	...(blocked === undefined ? {} : { blocked }),
});
await test("a finding that may not be said now gives no reminder, and one that may be said gives one", async () => {
	const kv = store();
	let entries = [point("old", "Silent mode held this back"), point("new")];
	const desk =
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- the reminder uses only these parts
		{
			storage: { transactionSync: <T>(run: () => T) => run() },
			conversations: new Conversations(kv, "shared:pr1", {
				...standing,
				readers: item,
				members: [],
			}),
			java: {
				address: "shared:pr1",
				together: async () => ({
					item: {
						entries,
						problems: ["old", "new"].map((id) => ({ id, serious: true, version: 1 })),
					},
				}),
			},
		} as unknown as Desk;
	assert.deepEqual(await unsaidNow(desk, "one"), ["new|7|work"]);
	assert.deepEqual(await unsaidNow(desk, "two"), []);
	// The reminder of the held one was not used up.
	entries = [point("old"), point("new")];
	assert.deepEqual(await unsaidNow(desk, "three"), ["old|7|work"]);
});
await test("a source that is gone takes the words of a call without an answer with it", () => {
	const conversations = new Conversations(store(), "shared:pr1", {
		...standing,
		readers: item,
		members: [],
	});
	wake(conversations);
	const started = conversations.wake();
	assert.ok(started);
	const look = new Date().toISOString();
	conversations.took(started.position, { from: look, to: look });
	const turn = conversations.turn(started.position);
	assert.ok(turn);
	conversations.call(turn, "say", "left", { text: "Copied" });
	conversations.sending(turn, "left", { text: "Copied" });
	assert.equal(conversations.inspect({ op: "waits", call: "left" }), true);
	conversations.call(turn, "say", "stays", { text: "Copied too" });
	const at = new Date().toISOString();
	conversations.apply(
		{
			at,
			cause: { source: "event", id: "u", at },
			body: { kind: "uncopy", from: "2026-01-01T00:00:00Z", to: at },
		},
		"u",
	);
	// The tool of the old transcript still runs. It learns nothing more, and sends nothing more.
	conversations.answer(turn, "left", { text: "Copied again" });
	assert.throws(() => conversations.sending(turn, "stays", { text: "Copied too" }), /Superseded/u);
	assert.throws(() => conversations.call(turn, "say", "new", { text: "Copied" }), /Superseded/u);
	assert.equal(conversations.current(turn), false);
	assert.equal(conversations.inspect({ op: "waits", call: "left" }), false);
	const now = conversations.turn(turn.position);
	assert.ok(now && conversations.current(now));
	assert.deepEqual(
		now.calls.map(({ key, request, result }) => ({ key, request, result })),
		[{ key: "left", request: {}, result: "Removed. Its answer is not known." }],
	);
});
// A private conversation and the session of a thread follow one rule.
const answerStaysAfter: typeof answerIn = (looked, items) => {
	const [inPrivate = false, inThread] = (["personal:1/7", "shared:pr1"] as const).map((address) =>
		answerIn(looked, items, address),
	);
	assert.equal(inThread, inPrivate);
	return inPrivate;
};
const answerIn = (
	looked: (conversations: Conversations, position: number) => void,
	items: readonly string[],
	address: "personal:1/7" | "shared:pr1" = "personal:1/7",
) => {
	const conversations = new Conversations(store(), address, standing);
	const at = new Date().toISOString();
	const message = {
		conversation: "main",
		surface: { kind: "app" },
		sender: "7",
		nativeId: "asked",
		revision: "1",
		at,
		text: "What did you see?",
		attachments: [],
	} as const;
	const cause = { source: "event", id: "e", at } as const;
	conversations.apply({ at, cause, body: { kind: "said", message } }, "asked");
	const [turn] = conversations.pending();
	assert.ok(turn);
	looked(conversations, turn.position);
	const now = conversations.turn(turn.position);
	assert.ok(now);
	conversations.finish(now, { state: "confirmed", nativeId: "answer" }, "The answer");
	const answer = conversations.messages("main").find((one) => one.text === "The answer");
	assert.ok(answer);
	const body = {
		kind: "uncopy",
		from: "2026-01-01T00:00:00Z",
		to: new Date().toISOString(),
		items: [...items],
	} as const;
	conversations.apply({ at, cause, body }, "gone");
	const stays = conversations.messages("main").some((one) => one.text === "The answer");
	// A card on the practice page reads its message by this id, and has nothing to show without it.
	const { entries } = z
		.object({ entries: z.array(z.object({ text: z.string() })) })
		.parse(conversations.inspect({ op: "timeline", section: "entries", ids: [answer.id] }));
	assert.deepEqual(entries, stays ? [{ text: "The answer" }] : []);
	return stays;
};
const answerStays = (looked: (conversations: Conversations, position: number) => void) =>
	answerStaysAfter(looked, ["pr1"]);
const showing = (items?: string[]) => (conversations: Conversations, position: number) => {
	conversations.looks(position, "one");
	conversations.looked(position, "one", items);
};
// One look that names nothing leaves the whole answer without names.
const partlyNamed = (conversations: Conversations, position: number) => {
	showing(["pr2"])(conversations, position);
	showing()(conversations, position);
	showing(["pr2"])(conversations, position);
};
await test("the end of an item keeps what rests only on other items", () => {
	assert.equal(answerStays(showing([])), true);
	assert.equal(answerStays(showing(["pr2"])), true);
	assert.equal(answerStays(showing(["pr2", "pr1"])), false);
	assert.equal(answerStays(showing()), false);
	assert.equal(answerStays(partlyNamed), false);
});
// A name for the code or history of a repository is never the same as the name of a change or an item in it.
await test("reading the code of a repository ends separately from reading one of its items", () => {
	assert.equal(answerStaysAfter(showing(["code:r1"]), ["code:r1"]), false, "its code ended");
	assert.equal(answerStaysAfter(showing(["code:r1"]), ["pr1"]), true, "another item in it ended");
	assert.equal(
		answerStaysAfter(showing(["pr1"]), ["code:r1"]),
		true,
		"only facts of the item were read",
	);
	assert.equal(
		answerStaysAfter(showing(["code:r1", "pr1"]), ["code:r2"]),
		true,
		"another repository ended",
	);
});
await test("a session that shows nothing of what ends keeps its open turns and its transcripts", () => {
	const kv = store();
	const conversations = new Conversations(kv, "shared:pr1", {
		...standing,
		readers: item,
		members: [],
	});
	wake(conversations);
	const turn = conversations.wake();
	assert.ok(turn);
	conversations.looked(turn.position, "one", ["pr1"]);
	const at = new Date().toISOString();
	const body = { kind: "uncopy", from: "2026-01-01T00:00:00Z", to: at } as const;
	const end = (id: string) => {
		conversations.apply(
			{ at, cause: { source: "event", id, at }, body: { ...body, items: [id] } },
			id,
		);
	};
	end("pr2");
	assert.equal(kv.get("reset"), undefined);
	assert.equal(conversations.turn(turn.position)?.transcript, turn.transcript);
	end("pr1");
	assert.equal(kv.get("reset"), true);
	assert.equal(conversations.turn(turn.position)?.transcript, turn.transcript + 1);
});
await test("a look that a stop of the process left open counts for the next transcript", () => {
	const conversations = new Conversations(store(), "shared:pr1", {
		...standing,
		readers: item,
		members: [],
	});
	wake(conversations);
	const turn = conversations.wake();
	assert.ok(turn);
	conversations.looks(turn.position, "one");
	conversations.reset();
	const { copied } = conversations.turn(turn.position) ?? {};
	assert.ok(copied);
	assert.equal(copied.items, undefined, "nobody can say what it showed");
});
await test("the end of an item starts a turn again whose call still looks", () => {
	const conversations = new Conversations(store(), "shared:pr1", {
		...standing,
		readers: item,
		members: [],
	});
	wake(conversations);
	const turn = conversations.wake();
	assert.ok(turn);
	conversations.looks(turn.position, "one");
	conversations.call(turn, "say", "stays", { text: "Copied" });
	const at = new Date().toISOString();
	const body = { kind: "uncopy", from: "2026-01-01T00:00:00Z", to: at, items: ["pr9"] } as const;
	conversations.apply({ at, cause: { source: "event", id: "u", at }, body }, "u");
	assert.equal(conversations.current(turn), false);
	assert.deepEqual(conversations.turn(turn.position)?.calls, []);
});
await test("a deleted question names its answer on the way to a tool", () => {
	const conversations = new Conversations(store(), "personal:1/7", standing);
	const surface = {
		kind: "tool",
		place: crypto.randomUUID(),
		conversation: crypto.randomUUID(),
	} as const;
	const at = new Date().toISOString();
	const cause = { source: "event", id: "e", at } as const;
	const message = {
		conversation: "main",
		surface,
		sender: "7",
		nativeId: "asked",
		revision: "1",
		at,
		text: "Said by mistake",
		attachments: [],
	};
	conversations.apply({ at, cause, body: { kind: "said", message } }, "asked");
	const [turn] = conversations.pending();
	assert.ok(turn);
	conversations.call(turn, "reply", "one", { text: "An answer" });
	conversations.sending(turn, "one", { text: "An answer" });
	conversations.apply({ at, cause, body: { kind: "unsaid", surface, nativeId: "asked" } }, "gone");
	assert.deepEqual(conversations.pending(), []);
	const session = "personal:1/7";
	assert.deepEqual(
		conversations.callbacks().flatMap((row) => (row.op === "reply" ? [row.body] : [])),
		[
			{
				key: `delete:${turn.id}`,
				to: { kind: "tool", place: surface.place },
				message: turn.id,
			},
		],
	);
	assert.deepEqual(
		conversations.callbacks().flatMap(({ op, body }) => (op === "removed" ? [body] : [])),
		[
			{ session, conversation: "main", message: "asked" },
			{ session, conversation: "main", message: turn.id, tool: true },
		],
	);
});

// A colleague asked about work whose author is erased later. Their answer leaves the tool and not only the store.
const withdrawn = (looked: string) => {
	const conversations = new Conversations(store(), "personal:1/7", standing);
	const surface = {
		kind: "tool",
		place: crypto.randomUUID(),
		conversation: crypto.randomUUID(),
	} as const;
	const at = new Date().toISOString();
	const cause = { source: "event", id: "e", at } as const;
	const message = {
		conversation: "main",
		surface,
		sender: "7",
		nativeId: "asked",
		revision: "1",
		at,
		text: "What did you see?",
		attachments: [],
	};
	conversations.apply({ at, cause, body: { kind: "said", message } }, "asked");
	const [turn] = conversations.pending();
	assert.ok(turn);
	showing([looked])(conversations, turn.position);
	const now = conversations.turn(turn.position);
	assert.ok(now);
	conversations.finish(now, { state: "confirmed", nativeId: "sent" }, "Words about the work");
	const body = {
		kind: "uncopy",
		from: "2026-01-01T00:00:00Z",
		to: new Date().toISOString(),
		items: ["pr1"],
	} as const;
	conversations.apply({ at, cause, body }, "gone");
	const deletion = {
		key: `delete:${turn.id}`,
		to: { kind: "tool", place: surface.place },
		message: turn.id,
	};
	const replies = conversations
		.callbacks()
		.flatMap((row) => (row.op === "reply" ? [row.body] : []));
	return { replies, deletion };
};

await test("an answer in a tool that rests on erased work is withdrawn there", () => {
	const { replies, deletion } = withdrawn("pr1");
	assert.deepEqual(replies, [deletion]);
	assert.deepEqual(withdrawn("pr2").replies, [], "an answer about other work stays");
});

await test("a corrected answer can depend on a later message in the same direct conversation", () => {
	const kv = store();
	const conversations = new Conversations(kv, "personal:1/7", standing);
	const at = new Date().toISOString();
	const cause = { source: "person", id: "7", at } as const;
	const surface = {
		kind: "tool",
		place: crypto.randomUUID(),
		conversation: crypto.randomUUID(),
	} as const;
	const ask = (nativeId: string) => {
		const message = {
			conversation: "main",
			surface,
			sender: "7",
			nativeId,
			revision: "1",
			at,
			text: nativeId,
			attachments: [],
		};
		conversations.apply({ at, cause, body: { kind: "said", message } }, nativeId);
	};
	const respond = (text: string) => {
		const [turn] = conversations.pending();
		assert.ok(turn);
		conversations.rests(
			turn,
			conversations.messages("main").filter((m) => m.deleted !== true),
			true,
		);
		conversations.finish(turn, confirmed("delivered"), text);
		return replyId(turn);
	};
	ask("question");
	const first = respond("original");
	ask("later");
	const second = respond("later answer");
	conversations.apply(
		{
			at,
			cause,
			body: { kind: "edited", surface, nativeId: "question", revision: "2", text: "new words" },
		},
		"edit",
	);
	assert.equal(respond("corrected"), first);
	assert.deepEqual(
		conversations.messages("main").map((row) => row.text),
		["new words", "corrected", "later", "later answer"],
	);
	conversations.apply(
		{ at, cause, body: { kind: "unsaid", surface, nativeId: "later" } },
		"delete",
	);
	assert.deepEqual(
		conversations.messages("main").map((row) => row.text),
		["new words", ""],
	);
	assert.deepEqual(
		conversations.callbacks().flatMap((row) => (row.op === "reply" ? [row.body.message] : [])),
		[first, second],
	);
});
const words = (id: string, text: string) => ({ item: "42", id, words: text });
const comment = (of: string) => ({ item: of, id: "1", words: "x" });
const wrote = (who: string, message = `of ${who}`) => ({
	item: "42",
	id: message,
	words: "x",
	who,
});
await test("what was told ends when it is not so any more", () => {
	const conversations = new Conversations(store(), "shared:42", standing);
	const left = (turn: string) => conversations.uncompared(turn, "main", false);
	conversations.tell([words("a", "old"), words("b", "same")], "main");
	conversations.tell([words("a", "new")], "main");
	assert.deepEqual(
		left("first"),
		[{ item: "42", here: true, told: [words("a", "old"), words("b", "same")] }],
		"a transcript holds the first words also after it heard the new ones",
	);
	conversations.compared("first", { gone: [], compared: ["42"] });
	assert.equal(conversations.stale(), undefined);
	assert.deepEqual(left("first"), [], "another try of the turn does not ask the tool again");
	assert.equal(left("second").length, 1, "the next turn does");
	conversations.compared("second", { gone: [words("a", "old")], compared: ["42"] });
	assert.deepEqual(conversations.stale(), [{ item: "42", id: "a" }]);
	conversations.renew();
	assert.equal(conversations.stale(), undefined);
	assert.deepEqual(left("third"), [], "no transcript and no note holds words any more");
});
await test("a turn compares a limited number of items, and the oldest make room", () => {
	mock.timers.enable({ apis: ["Date"], now: Date.parse("2027-01-01T00:00:00Z") });
	try {
		const conversations = new Conversations(store(), "shared:42", standing);
		for (let i = 0; i <= toldItems; i += 1) {
			conversations.tell([{ item: `item${String(i)}`, id: "a", words: "x" }], "main");
			mock.timers.tick(1000);
		}
		conversations.compared("turn", { gone: [], compared: [] });
		assert.deepEqual(conversations.stale(), [{ item: "item0", id: "a" }]);
	} finally {
		mock.timers.reset();
	}
});
await test("a deletion takes the notes that were written after the message was told", () => {
	mock.timers.enable({ apis: ["Date"], now: Date.parse("2027-01-01T00:00:00Z") });
	try {
		const conversations = new Conversations(store(), "shared:42", standing);
		const note = (id: string) => {
			const at = new Date().toISOString();
			conversations.memory.write(
				{
					id,
					text: id,
					sources: [],
					about: [],
					readers: standing.readers,
					by: "session",
					copied: { from: at, to: at, items: ["42"] },
				},
				null,
			);
			mock.timers.tick(1000);
		};
		const notes = () => conversations.memory.current().map(({ id }) => id);
		note("before");
		conversations.tell([{ item: "42", id: "a", words: "x" }], "main");
		mock.timers.tick(1000);
		note("after");
		conversations.deleted("42", "never told");
		assert.deepEqual(notes().toSorted(), ["after", "before"]);
		conversations.deleted("42", "a");
		assert.deepEqual(notes(), ["before"]);
		assert.deepEqual(conversations.uncompared("turn", "main", true), []);
	} finally {
		mock.timers.reset();
	}
});
await test("a turn compares its own conversation first, and work of a note that it shows", () => {
	const conversations = new Conversations(store(), "shared:42", standing);
	const note = (id: string, on: string) => {
		const at = new Date().toISOString();
		return conversations.memory.write(
			{
				id,
				text: id,
				sources: [],
				about: [],
				readers: standing.readers,
				by: "session",
				copied: { from: at, to: at, items: [on] },
			},
			null,
		);
	};
	conversations.tell([comment("1"), comment("2")], "elsewhere");
	conversations.tell([comment("3")], "main");
	const kept = note("kept", "1");
	const other = note("other", "7");
	const items = (notes: boolean) =>
		conversations.uncompared("turn", "main", notes).map((one) => [one.item, one.here]);
	assert.deepEqual(items(false), [["3", true]]);
	assert.deepEqual(items(true), [
		["3", true],
		["1", false],
	]);

	// Nobody could read the work of the note in time. The note stays, and this turn does not show it.
	conversations.compared("turn", { gone: [], compared: ["3"] });
	conversations.unsure(conversations.uncompared("turn", "main", true), true);
	assert.equal(conversations.stale(), undefined);
	assert.deepEqual(
		[kept, other].map((one) => conversations.sure(one)),
		[false, true],
	);

	// Nobody could read the work of the conversation in time. Its words go, and no note ends.
	conversations.unsure(conversations.uncompared("next", "main", true), true);
	assert.deepEqual(conversations.stale(), []);
	conversations.renew();
	assert.deepEqual(items(false), []);
	assert.deepEqual(
		conversations.memory.current().map(({ id }) => id),
		["kept", "other"],
	);
	conversations.unsure([], true);
	assert.equal(conversations.sure(kept), true);
});
await test("a person without a name keeps one number, and nobody else gets it", () => {
	const kv = store();
	let conversations = new Conversations(kv, "shared:42", standing);
	const at = "2027-01-01T00:00:00Z";
	const names = (...people: string[]) => {
		const news = conversations.named({
			state: "read",
			read: "",
			more: false,
			fromTop: false,
			items: ["42"],
			here: people.map((who) => ({ who, at, text: "x" })),
			top: [{ at, text: "mine" }],
			others: [],
			told: people.map((who) => wrote(who)),
		});
		assert.ok(news.state === "read");
		assert.deepEqual(news.top, [{ at, text: "mine" }], "a line without a person is its own");
		return news.here.map(({ by }) => by);
	};
	assert.deepEqual(names("writer:ana", "7"), ["Person 1", "Person 2"]);
	assert.deepEqual(names("7"), ["Person 2"], "Ana's comment is gone");
	// The process starts again.
	conversations = new Conversations(kv, "shared:42", standing);
	assert.deepEqual(names("8", "7", "writer:ana"), ["Person 3", "Person 2", "Person 1"]);

	conversations.forget("7");
	assert.deepEqual(names("9"), ["Person 4"], "an erased number is never used again");

	// No account names Ana. Their number goes with the last message that was told.
	conversations.tell([wrote("writer:ana")], "main");
	conversations.compared("turn", { gone: [wrote("writer:ana")], compared: ["42"] });
	conversations.renew();
	assert.deepEqual(names("writer:ana"), ["Person 5"]);
});
await test("news that was read before an erasure or a takeover brings no old account back", async () => {
	const kv = store();
	const conversations = new Conversations(kv, "shared:42", standing);
	const at = "2027-01-01T00:00:00Z";
	const line = (who: string) => ({ who, at, text: "x" });
	const news = (who: string) => ({
		state: "read" as const,
		read: "",
		more: false,
		fromTop: false,
		items: ["42"],
		here: [line(who), line(who)],
		top: [],
		others: [],
		told: [wrote(who, "late")],
	});
	const stored = () => JSON.stringify([...kv.list({})]);
	const read = async (who: string, meanwhile: () => void) => {
		let names: (string | undefined)[] = [];
		const attempt = conversations.questionRead(
			"turn",
			"main",
			async () => {
				await Promise.resolve();
				meanwhile();
				return news(who);
			},
			(found) => {
				const named = conversations.named(found);
				assert.ok(named.state === "read");
				names = named.here.map(({ by }) => by);
				return { items: found.items, told: found.told };
			},
		);
		await attempt.catch((error: unknown) => {
			assert.match(String(error), /Source removed/u);
		});
		return names;
	};
	const who = () =>
		[...kv.list<{ messages: { who?: string }[] }>({ prefix: "told:" })].flatMap(([, known]) =>
			known.messages.map((one) => one.who),
		);

	conversations.named(news("7"));
	conversations.tell([wrote("7"), wrote("8")], "main");
	await read("7", () => {
		conversations.forget("7");
	});
	assert.equal(kv.get("nameless:7"), undefined);
	assert.ok(!who().includes("7"), stored());
	assert.ok(who().includes("8"), "the messages of other people keep their person");
	// The server can still name the person until its own erasure ends. Nothing of that is stored.
	const names = await read("7", () => undefined);
	assert.equal(names.length, 2);
	assert.equal(names[0], names[1], "one person has one number in one piece of news");
	assert.equal(kv.get("nameless:7"), undefined);
	assert.ok(!who().includes("7"), stored());

	conversations.named(news("8"));
	const old = kv.get("nameless:8");
	const cause = { source: "system" as const, id: crypto.randomUUID(), at };
	await read("8", () => {
		conversations.apply({ at, cause, body: { kind: "rename", subject: "8", now: "9" } }, cause.id);
	});
	assert.equal(kv.get("nameless:8"), undefined);
	assert.equal(kv.get("nameless:9"), old);
	assert.ok(!who().includes("8") && who().includes("9"), stored());
});
await test("two turns that start together keep what each of them compared", () => {
	const conversations = new Conversations(store(), "shared:42", standing);
	conversations.tell([{ item: "42", id: "1", words: "x" }], "main");
	const open = (turn: string) => conversations.uncompared(turn, "main", false).length;
	conversations.compared("one", { gone: [], compared: ["42"] });
	conversations.compared("two", { gone: [], compared: ["42"] });
	assert.deepEqual([open("one"), open("two"), open("three")], [0, 0, 1]);
});
await test("a conversation hears what it lost until it reads it again", () => {
	const conversations = new Conversations(store(), "shared:42", standing);
	conversations.tell([comment("42"), comment("43"), comment("44")], "main");
	conversations.tell([comment("43")], "other");
	const left = conversations.uncompared("turn", "main", false, "44");
	assert.equal(left[0]?.item, "44", "the item where somebody asked comes first");
	conversations.unsure(left, false, new Set(["42"]));
	conversations.renew();
	assert.deepEqual(conversations.lost("main"), ["43", "44"], "nobody may read 42 any more");
	assert.deepEqual(conversations.lost("other"), ["43"]);
	conversations.tell([comment("43")], "main");
	assert.deepEqual(conversations.lost("main"), ["44"]);
	assert.deepEqual(conversations.lost("other"), ["43"]);
	// One conversation loses it again. The other one has not read it since.
	conversations.unsure(conversations.uncompared("next", "main", false), false);
	assert.deepEqual(conversations.lost("main"), ["43", "44"]);
	assert.deepEqual(conversations.lost("other"), ["43"]);
});

const inMain = (conversations: Conversations, nativeId: string, surface: Surface) => {
	const cause = { source: "person", id: "7", at: new Date().toISOString() } as const;
	const message = {
		conversation: "main",
		surface,
		sender: "7",
		nativeId,
		revision: "1",
		at: cause.at,
		text: nativeId,
		attachments: [],
	} as const;
	conversations.apply({ at: cause.at, cause, body: { kind: "said", message } }, nativeId);
	const turn = conversations.pending().at(-1);
	assert.ok(turn);
	return turn;
};
const privateChat = {
	kind: "tool",
	place: crypto.randomUUID(),
	conversation: crypto.randomUUID(),
} as const;
const heardBy = (conversations: Conversations, turn: Turn) =>
	conversations
		.unheard(turn)
		.filter((m) => m.position <= turn.position)
		.map((m) => m.text);
await test("the app hears each direct message once, also one that arrives while it answers", () => {
	const conversations = new Conversations(store(), "personal:17/7", standing);
	const first = inMain(conversations, "app 1", app);
	conversations.rests(first, [], true);
	const direct = inMain(conversations, "direct 1", privateChat);
	conversations.rests(direct, [], true);
	conversations.finish(first, confirmed("a"), "Answer in the app");
	conversations.finish(direct, confirmed("b"), "Answer in the tool");
	const second = inMain(conversations, "app 2", app);
	assert.deepEqual(heardBy(conversations, second), ["direct 1", "Answer in the tool"]);
	conversations.rests(second, conversations.unheard(second), false);
	// The same turn runs again.
	assert.deepEqual(heardBy(conversations, second), ["direct 1", "Answer in the tool"]);
	// It ends without words, so the next answer rests on what it heard.
	conversations.finish(second, { state: "quiet", reason: "Nothing to say" });
	const third = inMain(conversations, "app 3", app);
	assert.deepEqual(heardBy(conversations, third), []);
	conversations.rests(third, [], false);
	conversations.finish(third, confirmed("c"), "Answer after it");
	conversations.apply(
		{
			at: new Date().toISOString(),
			cause: { source: "person", id: "7", at: new Date().toISOString() },
			body: {
				kind: "edited",
				surface: privateChat,
				nativeId: "direct 1",
				revision: "2",
				text: null,
			},
		},
		"deleted",
	);
	assert.deepEqual(
		conversations.messages("main").map((m) => m.text),
		["app 1", "", "Answer in the app", "app 2", "app 3"],
	);
});
await test("a direct message leaves the news to the app", () => {
	const conversations = new Conversations(store(), "personal:17/7", standing);
	wake(conversations);
	const direct = inMain(conversations, "direct", privateChat);
	conversations.begin(direct, conversations.woken, { items: [] });
	conversations.finish(direct, confirmed("a"), "Answer");
	assert.ok(conversations.wake());
});
await test("a turn keeps no copy of the profile", () => {
	const conversations = new Conversations(store(), "personal:17/7", standing);
	const turn = inMain(conversations, "direct", privateChat);
	conversations.call(turn, "profile", "key", {});
	conversations.answer(turn, "key", { goals: [{ words: "Learn to test" }], preferences: [] });
	assert.equal(conversations.turn(turn.position)?.calls[0]?.result, "Saved");
	conversations.answer(turn, "key", { refused: "denied" });
	assert.deepEqual(conversations.turn(turn.position)?.calls[0]?.result, { refused: "denied" });
});
