// The limits of a turn. A conversation that no longer fits: the older part becomes a summary, and the
// person gets an answer. A model that never ends its turn: the turn ends. A tool that cannot work: it is
// not offered, or its refusal is an answer.

import assert from "node:assert/strict";
import { z } from "zod";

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
	const mentor = `session:${world.mentor("7")}`;
	assert.deepEqual(world.ends, [`${mentor}|limited`, `${mentor}|decided`]);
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
	const mentor = world.mentor("7");
	const step = { name: "practices", arguments: {} };
	world.script = () => {
		const { length } = world.prompts;
		if (length === 15) {
			// The next request fails, so the turn starts another try.
			world.lose("dispatch");
		}
		return length === 30 ? "stop" : step;
	};
	await world.open();
	await accepted(world.say("7", "Is this fine?"));
	await world.settled("the end of a turn that failed once and was stopped once", mentor);
	const tries = new Set(world.prompts.map(({ raw }) => raw.split("Input of this turn.").length));
	assert.ok(tries.size > 1, "the turn had more than one try");
	// The lost request counts too, and it never reached the model.
	assert.equal(world.prompts.length, 39, "neither a try nor a stop starts the count again");
	assert.deepEqual(world.ends, [`session:${mentor}|limited`]);
}
console.log("ok the steps of a turn count over its tries and a stop of the process");

const facts = {
	workspace: "17",
	members: ["7"],
	admins: [],
	places: { repo: { readers: ["7"] } },
	items: { pr1: { place: "repo", readers: ["7"], people: ["7"], revision: "A" } },
	history: {},
};
const work = "work:pr1" as const;
{
	await using world = new World(facts);
	const news = async (text: string) => {
		world.db.reply("pr1", text, "t9");
		world.db.wakes.push({ session: work, why: text });
		await world.settled(text, work);
	};
	world.missing.add("say");
	world.script = () => ({ name: "practices", arguments: {} });
	await world.open();
	await news("the first reply");
	assert.equal(world.prompts.length, 0, "a session that cannot write on its item asks no model");
	world.missing.clear();
	await news("the second reply");
	assert.equal(world.prompts.length, 40, "a turn that decided nothing waits for something new");
	assert.match(world.prompts[0]?.raw ?? "", /- 1: reply .*- 2: reply /u, "nothing is lost");
	world.script = () => ({ name: "end", arguments: { reason: "Read" } });
	await news("the third reply");
	assert.equal(world.prompts.length, 41);
	assert.match(world.prompts.at(-1)?.raw ?? "", /- 1: reply .*- 2: reply .*- 3: reply /u);
	assert.deepEqual(world.ends, [`session:${work}|limited`, `session:${work}|decided`]);
}
console.log("ok a work session that cannot write yet, and one that never ends its turn");
{
	await using world = new World(facts);
	for (const operation of ["brief", "send"]) {
		world.missing.add(operation);
	}
	world.refuses.add("quiet");
	const answers: string[] = [];
	world.script = ({ results }) => {
		answers.push(...results.slice(answers.length));
		return results.length === 0
			? { name: "quiet", arguments: {} }
			: { name: "reply", arguments: { text: "I could not do that." } };
	};
	await world.open();
	await accepted(world.say("7", "Write to me again."));
	await world.settled("the answer after a refusal", world.mentor("7"));
	assert.match(answers[0] ?? "", /^Refused \(invalid\)\. Nothing was done\./u);
	assert.equal(world.calls.filter(({ op }) => op === "quiet").length, 1, "it is not sent again");
	const { tools } = z
		.object({ tools: z.array(z.object({ function: z.object({ name: z.string() }) })) })
		.parse(JSON.parse(world.prompts[0]?.raw ?? ""));
	const offered = new Set(tools.map((tool) => tool.function.name));
	assert.ok(offered.has("quiet") && offered.has("take"));
	assert.ok(!offered.has("brief") && !offered.has("send"));
	assert.doesNotMatch(world.prompts[0]?.raw ?? "", /use brief or send/u);
}
console.log("ok a tool that Java does not have is not offered, and a refusal is an answer");
{
	await using world = new World(facts);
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
