// One person had two accounts. The Mentor of the account that stays takes the conversations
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
	name: "reply",
	arguments: { text: `You said: ${String(asked)}` },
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
const owner = (person: string) => ({ kind: "session", address: world.mentor(person) });
const input = async (person: string, key: string, body: object) =>
	world.post(
		world.mentor(person),
		"event",
		key,
		{ to: world.mentor(person), at, cause: { source: "person", id: person, at, root: key }, body },
		person,
	);
const query = async (person: string, section = "page") =>
	world.post(
		world.mentor(person),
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
		.parse(await world.inspect(world.mentor(person), { op: "timeline", section: "page" }, person));
	return content;
};
const texts = async (person: string) => {
	const rows = await page(person);
	return rows.map((one) => one.text);
};
const absorb = async (source: string, target: string, person?: string) =>
	world.post(
		world.mentor(target),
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
async function seed(person: string, read: string, vote: string, slack?: string) {
	const conversation = randomUUID();
	const turn = slack === undefined ? null : randomUUID();
	const request = slack === undefined ? null : `slack:T1:D1:${slack}`;
	const source = { workspace: "17", person, at };
	const rows = [
		{
			...source,
			type: "room",
			id: conversation,
			parent: null,
			fork: null,
			epoch: "1",
			read,
			cleared: null,
			active: at,
			team: null,
			user: null,
			channel: null,
		},
		...["USER", "ANSWER"].map((kind) => ({
			...source,
			type: "entry",
			id: randomUUID(),
			conversation,
			surface: slack === undefined ? "APP" : "SLACK",
			request: kind === "USER" ? request : null,
			basis: null,
			kind,
			seq: kind === "USER" ? "1" : "2",
			revision: "1",
			edited: null,
			cleared: false,
			redacted: null,
			vote: kind === "ANSWER" ? vote : null,
			turn,
			native: slack !== undefined && kind === "USER" ? slack : null,
			channel: slack === undefined ? null : "D1",
			team: slack === undefined ? null : "T1",
			words: `${kind} ${person}`,
			payload: null,
		})),
		...(turn === null
			? []
			: [
					{
						...source,
						type: "turn",
						id: turn,
						conversation,
						surface: "SLACK",
						request,
						basis: null,
						status: "DONE",
						run: randomUUID(),
						started: at,
						finished: at,
						error: null,
						details: { attempt: 1 },
					},
				]),
		null,
	];
	let previous = "";
	for (const [ordinal, row] of rows.entries()) {
		const answer = await world.post(world.mentor(person), "control", `import-${String(ordinal)}`, {
			owner: owner(person),
			generation: 1,
			op: "import",
			ordinal,
			previous,
			row,
		});
		assert.ok(answer.ok, JSON.stringify(answer));
		previous = z.object({ digest: z.string() }).parse(answer.value).digest;
	}
	return conversation;
}

const kept = await seed("7", at, "HELPFUL");
await seed("8", later, "NOT_HELPFUL");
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
			world.mentor(person),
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
			await world.post(world.mentor(person), "control", "x", body, person),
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
		["ANSWER 7", "HELPFUL"],
		["USER 8", undefined],
		["ANSWER 8", "NOT_HELPFUL"],
	],
);
assert.ok(
	combined.every((one, i) => one.conversationId === kept && one.seq > (combined[i - 1]?.seq ?? 0)),
);
assert.equal(combined[2]?.id, question.id);
const snapshot = z
	.object({ lastReadAt: z.string() })
	.parse(await world.inspect(world.mentor("7"), { op: "timeline", section: "snapshot" }, "7"));
assert.equal(snapshot.lastReadAt, later);
// Two notes had the same id. Both are there, and all belong to the account that stays.
const notes = z
	.array(z.object({ text: z.string(), by: z.string(), about: z.array(z.string()) }))
	.parse(await world.inspect(world.mentor("7"), { op: "notes", after: 0 }, "7"));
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
console.log("ok one Mentor from two");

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
await seed("10", at, "HELPFUL");
assert.deepEqual(await absorb("10", "9"), running(0));
const erase = { owner: owner("9"), generation: 1, op: "erase" };
await world.holds(["USER 10", "USER 7", "Private 3"]);
await accepted(world.post(world.mentor("9"), "control", "erase", erase));
await world.restart();
await complete("10", "9");
for (const person of ["9", "10"]) {
	assert.deepEqual(await query(person), gone);
}
await world.forgets(["USER 10", "USER 7", "Private 3"]);
console.log("ok a chain, and erasure during a move");

// A converted direct message keeps its place in the tool through two moves.
const ts = "1700000000.000001";
await seed("11", at, "HELPFUL", ts);
await seed("12", at, "NOT_HELPFUL");
const [original] = await page("11");
assert.ok(original);
await complete("11", "12");
const surface = (channel: string) => ({ kind: "tool", connection: "T1", channel });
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
		world.mentor(person),
		"event",
		randomUUID(),
		{
			to: world.mentor(person),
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
assert.deepEqual(await texts("12"), ["USER 12", "ANSWER 12", "Revised question", "ANSWER 11"]);
const revised = await page("12");
assert.equal(revised[2]?.id, original.id);
await complete("12", "13");
await accepted(revise("13", "1700000004.000001", null));
await accepted(revise("13", "1700000005.000001", "Too late"));
assert.deepEqual(await texts("13"), ["USER 12", "ANSWER 12", ""]);
console.log("ok a direct message through two moves");
