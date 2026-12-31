// What must not end a conversation. A conversation that no longer fits: the older part becomes a summary, and the
// person gets an answer. A model that never ends its turn: the turn ends. A model that names an item that is
// not there: the server refuses what the session owes for it, and the next question gets its answer.

import assert from "node:assert/strict";

import { accepted, World } from "./session-world.ts";

async function long(context: number, turns: number) {
	await using world = new World({
		workspace: "17",
		members: ["7"],
		admins: [],
		places: {},
		items: {},
		history: {},
	});
	world.context = context;
	world.script = ({ asked }) => ({
		name: "reply",
		arguments: { text: `Read ${String(asked).slice(0, 10).trim()}` },
	});
	await world.open();
	const maya = world.mentor("7");
	const latest = async () => {
		const answers = await world.answers("7");
		return answers.at(-1);
	};
	for (let n = 1; n <= turns; n += 1) {
		const name = `Message ${String(n)}`;
		await accepted(world.say("7", `${name} ${"abcd ".repeat(12_000)}`));
		await world.settled(`the answer to ${name}`, maya);
		assert.equal(await latest(), `Read ${name}`);
	}
	assert.ok(world.summed.length > 0, "a summary was made");
	assert.match(world.summed[0] ?? "", /Message 1 abcd/u);
	const last = world.prompts.at(-1)?.raw ?? "";
	assert.match(last, new RegExp(`Summary ${String(world.summed.length)}`, "u"));
	assert.doesNotMatch(last, /Message 1 abcd/u);
	assert.equal(world.prompts.length, turns, "each message was answered with one request");
	// Another model. The conversation opens again with its newest messages, and they fit too.
	world.model = "two";
	await accepted(world.say("7", "Still there?"));
	await world.settled("an answer from the other model", maya);
	assert.equal(await latest(), "Read Still ther");
	const opened = world.prompts.at(-1)?.raw ?? "";
	assert.match(opened, new RegExp(`Message ${String(turns)} abcd`, "u"));
	assert.doesNotMatch(opened, /Message 1 abcd/u);
}
await long(100_000, 9);
console.log("ok a model with a small context");
// The bytes of one request end before the tokens of this model do.
await long(1_000_000, 11);
console.log("ok a model with a large context");

{
	await using world = new World({
		workspace: "17",
		members: ["7"],
		admins: [],
		places: {},
		items: {},
		history: {},
	});
	world.script = () => ({ name: "practices", arguments: {} });
	await world.open();
	await accepted(world.say("7", "Is this fine?"));
	await world.settled("the end of a turn that never decides", world.mentor("7"));
	assert.equal(world.prompts.length, 40, "it is not tried again");
	assert.deepEqual(await world.answers("7"), []);
	world.script = () => ({ name: "reply", arguments: { text: "Yes." } });
	await accepted(world.say("7", "And now?"));
	await world.settled("the answer to the next question", world.mentor("7"));
	const answers = await world.answers("7");
	assert.equal(answers.at(-1), "Yes.");
}
console.log("ok a model that never ends its turn");

{
	await using world = new World({
		workspace: "17",
		members: ["7"],
		admins: [],
		places: {},
		items: {},
		history: {},
	});
	world.script = ({ results }) =>
		results.length === 0
			? { name: "take", arguments: { item: "nowhere", entries: ["p1|7|private"] } }
			: { name: "reply", arguments: { text: "I cannot see it." } };
	await world.open();
	await accepted(world.say("7", "What about that one?"));
	await world.settled("the answer about an item that is not there", world.mentor("7"));
	assert.ok(world.calls.some(({ op }) => op === "spoken"));
	world.script = () => ({ name: "reply", arguments: { text: "Yes." } });
	await accepted(world.say("7", "And now?"));
	await world.settled("the answer to the next question", world.mentor("7"));
	const answers = await world.answers("7");
	assert.equal(answers.at(-1), "Yes.");
}
console.log("ok a model that names an item that is not there");
