import assert from "node:assert/strict";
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
const day = 86_400_000;
const ago = (days: number) => new Date(Date.now() - days * day).toISOString();
const message = z.object({ text: z.string(), deleted: z.boolean().optional(), sender: z.string() });
const messages = async (person: string) => {
	const { content } = z
		.object({ content: z.array(message) })
		.parse(
			await world.inspect(
				world.personal(person),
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
const counts = async (person: string, expected: number) => {
	const all = await words(person);
	return all.length === expected;
};
const notes = async (person: string) => {
	const rows = z
		.array(z.object({ id: z.string() }))
		.parse(await world.inspect(world.personal(person), { op: "notes", after: 0 }, person));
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

const owner = { kind: "session", address: world.personal("7") };
const control = async (op: string) =>
	accepted(world.post(owner.address, "control", op, { owner, generation: 1, op }));
const old = "Remember old";
await accepted(world.say("7", old, "old", ago(900)));
await world.until("the old answer", async () => counts("7", 2));
await accepted(world.say("7", "Remember new", "new"));
await world.until("the new answer", async () => counts("7", 4));
await control("close");
assert.deepEqual(await words("7"), [
	old,
	"You said: Remember old",
	"Remember new",
	"You said: Remember new",
]);
assert.deepEqual(await notes("7"), ["new", "old"]);
assert.ok(!world.calls.some((call) => call.op === "retention"));
const asks = world.prompts.length;
await world.holds([old, "Noted Remember new"]);
await control("erase");
await control("erase");
assert.deepEqual(await world.say("7", "Again"), { ok: false, reason: "gone" });
assert.equal(world.prompts.length, asks);
await world.forgets([old, "Noted Remember new"]);
