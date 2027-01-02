// One person had two accounts. The personal session of the account that stays takes the conversations
// and notes of the other, page by page. The process stops between the pages. While the move
// runs, both Mentors refuse everything, so no message is lost between them.

import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { z } from "zod";

import { accepted, World } from "./session-world.ts";

await using world = new World({
	workspace: "17",
	members: ["7", "8", "9", "10", "11", "12", "13"],
	admins: [],
	places: {},
	items: {},
	history: {},
});
world.script = ({ asked }) => ({
	words: `You said: ${String(asked)}`,
});
await world.open();
const at = "2026-01-01T00:00:00Z";
const later = "2026-01-02T00:00:00Z";
const denied = { ok: false, reason: "denied" };
const conflict = { ok: false, reason: "conflict" };
const gone = { ok: false, reason: "gone" };
const invalid = { ok: false, reason: "invalid" };
const finished = { ok: true, value: { state: "finished" } };
const running = (progress: number) => ({ ok: true, value: { state: "running", progress } });
const owner = (person: string) => ({ kind: "session", address: world.personal(person) });
const input = async (person: string, key: string, body: object) =>
	world.post(
		world.personal(person),
		"event",
		key,
		{
			to: world.personal(person),
			at,
			cause: { source: "person", id: person, at, root: key },
			body,
		},
		person,
	);
const direct = { kind: "tool", place: crypto.randomUUID(), conversation: crypto.randomUUID() };
const surface = (channel: string) =>
	channel === "D1" ? direct : { ...direct, conversation: crypto.randomUUID() };
const query = async (person: string, section = "page") =>
	world.post(
		world.personal(person),
		"inspect",
		"check",
		{ owner: owner(person), query: { op: "timeline", section } },
		person,
	);
const page = async (person: string) => {
	const { content } = z
		.object({
			content: z.array(
				z.object({
					id: z.uuid(),
					text: z.string(),
					nativeId: z.string(),
					seq: z.number(),
					vote: z.string().optional(),
					conversationId: z.uuid(),
				}),
			),
		})
		.parse(
			await world.inspect(world.personal(person), { op: "timeline", section: "page" }, person),
		);
	return content;
};
const texts = async (person: string) => {
	const rows = await page(person);
	return rows.map((one) => one.text);
};
const absorb = async (source: string, target: string, person?: string) =>
	world.post(
		world.personal(target),
		"control",
		`absorb/${source}`,
		{ owner: owner(target), generation: 1, op: "absorb", source },
		person,
	);
async function complete(source: string, target: string) {
	for (let step = 0; step < 20; step += 1) {
		const moved = await absorb(source, target);
		if (moved.ok) {
			const state = await absorb(source, target);
			if (JSON.stringify(state) === JSON.stringify(finished)) {
				return;
			}
		}
	}
	assert.fail("The move did not finish");
}
const mark = (message: string, op: string) => ({
	kind: "mark",
	conversation: "main",
	message,
	op,
});
// One question with its answer and its vote. With `slack`, the person asked it in a direct message.
async function seed(person: string, read: string, vote: "up" | "down", slack?: string) {
	const nativeId = slack ?? `asked-${person}`;
	await accepted(
		input(person, slack === undefined ? nativeId : `slack:T1:D1:${slack}`, {
			kind: "said",
			message: {
				conversation: "main",
				surface: slack === undefined ? { kind: "app" } : surface("D1"),
				sender: person,
				nativeId,
				revision: slack ?? "1",
				at,
				text: `USER ${person}`,
				attachments: [],
			},
		}),
	);
	await world.until(`the answer to ${person}`, async () => {
		const rows = await page(person);
		return rows.length === 2;
	});
	const [, answer] = await page(person);
	assert.ok(answer);
	await accepted(input(person, `vote-${person}`, mark(answer.nativeId, vote)));
	await accepted(input(person, `read-${person}`, mark(`at:${read}`, "read")));
	return answer.conversationId;
}

const kept = await seed("7", at, "up");
await seed("8", later, "down");
const [question] = await page("8");
assert.ok(question);
const thread = `thread:${question.id}`;
const followUp = (sender: string) => ({
	kind: "said",
	message: {
		conversation: thread,
		surface: { kind: "app" },
		sender,
		nativeId: "follow-up",
		revision: "1",
		at,
		replyTo: question.id,
		text: "Why did it fail?",
		attachments: [],
	},
});
const replies = async (person: string) =>
	JSON.stringify(
		await world.inspect(
			world.personal(person),
			{ op: "timeline", section: "thread", id: question.id },
			person,
		),
	);
await accepted(input("8", "follow-up", followUp("8")));
await world.until("the reply", async () => {
	const said = await replies("8");
	return said.includes("You said: Why");
});
for (let i = 0; i < 40; i += 1) {
	await accepted(
		input("8", `note-${String(i)}`, {
			kind: "note",
			id: String(i),
			expectedRevision: null,
			text: `Private ${String(i)}`,
		}),
	);
}
await accepted(
	input("7", "note-7", { kind: "note", id: "3", expectedRevision: null, text: "Maya's own" }),
);

assert.deepEqual(await absorb("8", "7", "7"), denied);
assert.deepEqual(await absorb("7", "7"), denied);
assert.deepEqual(await absorb("8".repeat(20), "7"), invalid);
assert.deepEqual(await absorb("08", "7"), invalid);
assert.deepEqual(await absorb("8", "7"), running(0));
async function fenced() {
	for (const person of ["7", "8"]) {
		assert.deepEqual(await query(person), conflict);
		assert.deepEqual(await world.say(person, "Hello?"), conflict);
		const body = { owner: owner(person), generation: 1, op: "export" };
		assert.deepEqual(
			await world.post(world.personal(person), "control", "x", body, person),
			conflict,
		);
	}
}
await fenced();
await world.restart();
await fenced();
assert.deepEqual(await absorb("8", "7"), running(1));
await world.restart();
await fenced();
await complete("8", "7");
await world.restart();
assert.deepEqual(await absorb("8", "7"), finished);
assert.deepEqual(await query("8"), gone);

const combined = await page("7");
assert.deepEqual(
	combined.map((one) => [one.text, one.vote]),
	[
		["USER 7", undefined],
		["You said: USER 7", "HELPFUL"],
		["USER 8", undefined],
		["You said: USER 8", "NOT_HELPFUL"],
	],
);
assert.ok(
	combined.every((one, i) => one.conversationId === kept && one.seq > (combined[i - 1]?.seq ?? 0)),
);
assert.equal(combined[2]?.id, question.id);
// The export has the words of both accounts, and nobody else reads them.
let exported = "";
let cursor: string | undefined;
do {
	const part = await world.post(world.personal("7"), "control", `export ${String(cursor)}`, {
		owner: owner("7"),
		generation: 1,
		op: "export",
		cursor,
	});
	exported += JSON.stringify(part);
	({ cursor } = z.object({ value: z.object({ cursor: z.string().optional() }) }).parse(part).value);
} while (cursor !== undefined);
for (const words of ["USER 7", "USER 8", "Private 3", "Maya's own"]) {
	assert.ok(exported.includes(words), words);
}
for (const other of ["8", "9"]) {
	const read = { owner: owner("7"), query: { op: "timeline", section: "page" } };
	assert.deepEqual(await world.post(world.personal("7"), "inspect", "check", read, other), denied);
}
// The public id of the conversation still opens it.
const byId = { op: "timeline", section: "page", conversation: kept };
assert.match(JSON.stringify(await world.inspect(world.personal("7"), byId, "7")), /USER 8/u);
const snapshot = z
	.object({ lastReadAt: z.string() })
	.parse(await world.inspect(world.personal("7"), { op: "timeline", section: "snapshot" }, "7"));
assert.equal(snapshot.lastReadAt, later);
// Two notes had the same id. Both are there, and all belong to the account that stays.
const notes = z
	.array(z.object({ text: z.string(), by: z.string(), about: z.array(z.string()) }))
	.parse(await world.inspect(world.personal("7"), { op: "notes", after: 0 }, "7"));
assert.equal(notes.length, 41);
assert.ok(
	notes.some((one) => one.text === "Private 3") && notes.some((one) => one.text === "Maya's own"),
);
assert.ok(notes.every((one) => one.by === "7" && one.about.join("") === "7"));
// A repeat of what the other account sent is the same input.
await accepted(input("7", "follow-up", followUp("7")));
assert.deepEqual(await input("8", "follow-up", followUp("8")), gone);
const once = await replies("7");
assert.equal(once.match(/"text":"Why did it fail/gu)?.length, 1);
console.log("ok one personal session from two");

await complete("7", "9");
await complete("8", "7");
assert.deepEqual(await query("7"), gone);
const joined = await page("9");
assert.deepEqual(
	joined.map((one) => one.id),
	combined.map((one) => one.id),
);
await accepted(
	input("9", "erase", {
		kind: "mark",
		conversation: "main",
		message: question.nativeId,
		op: "erase",
	}),
);
const erased = await page("9");
assert.equal(erased[2]?.text, "");
// The account that stays is erased while the move runs. Nothing of either is left.
await seed("10", at, "up");
assert.deepEqual(await absorb("10", "9"), running(0));
const erase = { owner: owner("9"), generation: 1, op: "erase" };
await world.holds(["USER 10", "USER 7", "Private 3"]);
await accepted(world.post(world.personal("9"), "control", "erase", erase));
await world.restart();
await complete("10", "9");
for (const person of ["9", "10"]) {
	assert.deepEqual(await query(person), gone);
}
await world.forgets(["USER 10", "USER 7", "Private 3"]);
console.log("ok a chain, and erasure during a move");

// A direct message keeps its place in the tool through two moves.
const ts = "1700000000.000001";
await seed("11", at, "up", ts);
await seed("12", at, "down");
const [original] = await page("11");
assert.ok(original);
await complete("11", "12");
const retry = async (text: string) =>
	input("12", `slack:T1:D1:${ts}`, {
		kind: "said",
		message: {
			conversation: "main",
			surface: surface("D1"),
			sender: "12",
			nativeId: ts,
			revision: ts,
			at,
			text,
			attachments: [],
		},
	});
const prior = await page("12");
await accepted(retry("USER 11"));
assert.deepEqual(await page("12"), prior);
assert.deepEqual(await retry("Changed question"), conflict);
const revise = async (person: string, revision: string, text: string | null, channel = "D1") =>
	world.post(
		world.personal(person),
		"event",
		randomUUID(),
		{
			to: world.personal(person),
			at: later,
			cause: { source: "person", id: person, at, root: "edit" },
			body: { kind: "edited", surface: surface(channel), nativeId: ts, revision, text },
		},
		person,
	);
assert.deepEqual(await revise("11", "1700000002.000001", "Old account"), gone);
await accepted(revise("12", "1700000002.000001", "Other channel", "D2"));
const before = await texts("12");
assert.equal(before[2], "USER 11");
await accepted(revise("12", "1700000002.000001", "Revised question"));
await accepted(revise("12", "1700000001.000001", "Stale revision"));
await world.until("the original delivery is corrected", async () => {
	const all = await texts("12");
	return all.at(-1) === "You said: Revised question";
});
assert.deepEqual(await texts("12"), [
	"USER 12",
	"You said: USER 12",
	"Revised question",
	"You said: Revised question",
]);
const revised = await page("12");
assert.equal(revised[2]?.id, original.id);
await complete("12", "13");
await accepted(revise("13", "1700000004.000001", null));
await accepted(revise("13", "1700000005.000001", "Too late"));
assert.deepEqual(await texts("13"), ["USER 12", "You said: USER 12", ""]);
console.log("ok a direct message through two moves");

// The engine stops right after the erasure, before it deleted the old logs. Nobody uses the session again.
await world.holds(["USER 12"]);
await accepted(
	world.post(world.personal("13"), "control", "erase-13", {
		owner: owner("13"),
		generation: 1,
		op: "erase",
	}),
);
await world.restart();
await world.forgets(["USER 11", "USER 12", "Revised question"]);
console.log("ok an engine that stops right after an erasure");
