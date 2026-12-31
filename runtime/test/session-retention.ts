// A session erases its own words by age: PostgreSQL holds no copy of them that a job could
// erase. This must hold for a conversation that is in use and for a converted history that is
// closed and that nobody opens again, also when the process stops between the two.

import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { z } from "zod";

import { accepted, World } from "./session-world.ts";

await using world = new World({
	workspace: "17",
	members: ["7", "8"],
	admins: [],
	places: {},
	items: {},
	history: {},
});
const jonas = world.mentor("8");
const day = 86_400_000;
const ago = (days: number) => new Date(Date.now() - days * day).toISOString();
const message = z.object({ text: z.string(), deleted: z.boolean().optional(), sender: z.string() });
const messages = async (person: string) => {
	const { content } = z
		.object({ content: z.array(message) })
		.parse(
			await world.inspect(
				world.mentor(person),
				{ op: "entries", conversation: "main", size: 100 },
				person,
			),
		);
	return content;
};
const words = async (person: string) => {
	const rows = await messages(person);
	return rows.map((one) => one.text).toReversed();
};
// The words are these, from the oldest message on.
const reads = async (person: string, expected: string) => {
	const all = await words(person);
	return all.join("|") === expected;
};
const counts = async (person: string, expected: number) => {
	const all = await words(person);
	return all.length === expected;
};
const notes = async (person: string) => {
	const rows = z
		.array(z.object({ id: z.string() }))
		.parse(await world.inspect(world.mentor(person), { op: "notes", after: 0 }, person));
	return rows.map((note) => note.id).toSorted();
};

world.script = ({ asked, results }) => {
	if (asked?.startsWith("Remember") === true && results.length === 0) {
		return {
			name: "note",
			arguments: { id: asked.slice(9), text: `Noted ${asked}`, about: ["7"], sources: [] },
		};
	}
	return { name: "reply", arguments: { text: `You said: ${String(asked)}` } };
};
await world.open();

// A converted conversation of Jonas, who left. It is closed and no person opens it again.
const room = randomUUID();
const source = { workspace: "17", person: "8" };
const entry = (kind: string, days: number, text: string) => ({
	...source,
	type: "entry",
	id: randomUUID(),
	at: ago(days),
	conversation: room,
	surface: "APP",
	request: null,
	basis: null,
	kind,
	seq: "1",
	revision: "1",
	edited: null,
	cleared: false,
	redacted: null,
	vote: null,
	turn: null,
	native: null,
	channel: null,
	team: null,
	words: text,
	payload: { text },
});
const history = [
	{
		...source,
		type: "room",
		id: room,
		at: ago(500),
		parent: null,
		fork: null,
		epoch: "1",
		read: null,
		cleared: null,
		active: ago(1),
		team: null,
		user: null,
		channel: null,
	},
	entry("USER", 390, "An old question"),
	entry("ANSWER", 390, "An old answer"),
	entry("SUMMARY", 20, "A summary of the old question"),
	entry("TOOL_RESULT", 40, "A copy of a channel"),
	entry("USER", 20, "A new question"),
	entry("ANSWER", 20, "A new answer"),
	null,
];
const receipt = z.object({ count: z.int(), digest: z.string() });
// The retention is 400 days, and Java gives a date two weeks earlier.
const soon = () => new Date(Date.now() + 5000).toISOString();
world.retention = { messages: ago(386), copies: ago(30), next: soon() };
world.dieOn("retention", "after");
let previous = "";
for (const [ordinal, row] of history.entries()) {
	const answer = await world.post(jonas, "control", `import-${String(ordinal)}`, {
		owner: { kind: "session", address: jonas },
		generation: 1,
		op: "import",
		ordinal,
		row,
		previous,
	});
	assert.ok(answer.ok, JSON.stringify(answer));
	previous = receipt.parse(answer.value).digest;
}
const closed = await world.post(jonas, "control", "close", {
	owner: { kind: "session", address: jonas },
	generation: 1,
	op: "close",
});
assert.ok(closed.ok);
await world.until("the closed history erased what is old", async () =>
	reads("8", "||A new question|A new answer"),
);
assert.deepEqual(world.pendingDeaths, []);
const kept = await messages("8");
assert.deepEqual(
	kept.map((one) => one.deleted === true),
	[false, false, true, true],
);
assert.equal(world.prompts.length, 0, "erasing by age asks no model");
const stored = world.stored();
for (const gone of ["An old question", "An old answer", "A summary of", "A copy of a channel"]) {
	assert.ok(!stored.includes(gone), gone);
}
assert.ok(stored.includes("A new question"));
// It is asked again at the next date, although nothing wakes a closed session.
world.retention = { messages: ago(10), copies: ago(30), next: "2100-01-01T00:00:00Z" };
await world.until("the closed history erased the rest", async () => reads("8", "|||"));
assert.ok(!world.stored().includes("A new question"));
console.log("ok a closed converted history");

// Maya's conversation is in use. A note goes with the message that it came from.
world.retention = { messages: ago(386), copies: ago(30), next: soon() };
await accepted(world.say("7", "Remember old", "old", ago(385)));
await world.until("the first answer", async () => counts("7", 2));
await accepted(world.say("7", "Remember new", "new"));
await world.until("the second answer", async () => counts("7", 4));
assert.deepEqual(await notes("7"), ["new", "old"]);
// The next weekly date: the old message is past the limit now. The process stops when Java
// has given the dates.
world.retention = { messages: ago(384), copies: ago(30), next: "2100-01-01T00:00:00Z" };
world.dieOn("retention", "after");
await world.until("the old message is gone", async () => {
	const [oldest] = await words("7");
	return oldest === "";
});
assert.deepEqual(await words("7"), [
	"",
	"You said: Remember old",
	"Remember new",
	"You said: Remember new",
]);
assert.deepEqual(await notes("7"), ["new"]);
const before = world.prompts.length;
await accepted(world.say("7", "Hello", "hello"));
await world.until("the third answer", async () => counts("7", 6));
const opened = world.prompts.slice(before).map((one) => one.raw);
assert.ok(opened.length > 0);
for (const raw of opened) {
	assert.match(raw, /Earlier in this conversation:/u);
	assert.ok(!raw.includes("Noted Remember old"));
}
// Nothing keeps the old words: no row, no note and no transcript. Hephaestus's own answer
// is younger than the limit and stays.
assert.equal(world.stored().split("Noted Remember old").length, 1);
console.log("ok a conversation in use");

// What a tool returned ends at its own, shorter limit. The messages and the notes stay.
world.retention = { messages: ago(386), copies: ago(30), next: soon() };
await accepted(world.say("9", "Remember this", "this"));
await world.until("the answer that rests on a tool", async () => counts("9", 2));
// The note has these words, and so has each transcript that holds the call.
const places = () => world.stored().split("Noted Remember this").length - 1;
assert.ok(places() > 1);
world.retention = {
	messages: ago(386),
	copies: new Date().toISOString(),
	next: "2100-01-01T00:00:00Z",
};
const asked = () =>
	world.calls.filter((one) => one.op === "retention" && one.owner.includes(world.mentor("9")))
		.length;
const first = asked();
await world.until("the next date", () => asked() > first);
await accepted(world.say("9", "Hello", "hello"));
await world.until("the next answer", async () => counts("9", 4));
assert.equal(places(), 1);
assert.deepEqual(await words("9"), [
	"Remember this",
	"You said: Remember this",
	"Hello",
	"You said: Hello",
]);
assert.deepEqual(await notes("9"), ["this"]);
console.log("ok a copy ends before the conversation");
