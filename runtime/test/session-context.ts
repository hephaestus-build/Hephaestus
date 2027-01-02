// The limits of a turn. A conversation that no longer fits: the older part becomes a summary, and the
// person gets an answer. A model that never ends its turn: the turn ends. A tool that cannot work: it is
// not offered, or its refusal is an answer.

import assert from "node:assert/strict";
import { setTimeout as delay } from "node:timers/promises";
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
		words: `Read ${String(asked).slice(0, 10).trim()}`,
	});
	await world.open();
	const maya = world.personal("7");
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
	// Background compaction can finish after the request has taken its transcript.
	const used = Number(/Summary (?<count>\d+)/u.exec(last)?.groups?.count);
	assert.ok(used > 0 && used >= world.summed.length - 1 && used <= world.summed.length);
	for (const [index, summary] of world.summed.entries()) {
		if (index > 0) {
			assert.match(summary, new RegExp(`Summary ${index}\\b`, "u"));
		}
	}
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
await long(100_000, 10);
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
	await world.settled("the end of a turn that never decides", world.personal("7"));
	assert.equal(world.prompts.length, 40, "it is not tried again");
	assert.deepEqual(await world.answers("7"), []);
	world.script = () => ({ name: "reply", arguments: { text: "Yes." } });
	await accepted(world.say("7", "And now?"));
	await world.settled("the answer to the next question", world.personal("7"));
	const answers = await world.answers("7");
	assert.equal(answers.at(-1), "Yes.");
	const personal = `session:${world.personal("7")}`;
	assert.deepEqual(world.ends, [`${personal}|limited`, `${personal}|decided`]);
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
	const personal = world.personal("7");
	const step = { name: "practices", arguments: {} };
	world.script = () => {
		const { length } = world.prompts;
		if (length === 15) {
			// The turn starts another try.
			return "fail";
		}
		return length === 30 ? "stop" : step;
	};
	await world.open();
	await accepted(world.say("7", "Is this fine?"));
	await world.settled("the end of a turn that failed once and was stopped once", personal);
	const tries = new Set(world.prompts.map(({ raw }) => raw.split("Input of this turn.").length));
	assert.deepEqual([...tries], [2], "Pi retries the same input without adding a copy");
	assert.equal(world.prompts.length, 40, "neither a try nor a stop starts the count again");
	assert.deepEqual(world.ends, [`session:${personal}|limited`]);
}
console.log("ok the steps of a turn count over its tries and a stop of the process");

// Longer than the alarm of a session that has work, so a call that repeats at once is seen.
const alarm = 6000;
const facts = {
	workspace: "17",
	members: ["7"],
	admins: [],
	places: { repo: { readers: ["7"] } },
	items: { pr1: { place: "repo", readers: ["7"], people: ["7"], revision: "A" } },
	history: {},
};
const work = "shared:pr1" as const;
// A model also reads the news of the turns before. Only the last section is what this turn was given.
const repliesIn = (prompt: { raw: string } | undefined) =>
	(
		prompt?.raw
			.split("This arrived since you last read")
			.at(-1)
			?.match(/- reply \(thread:/gu) ?? []
	).length;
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
	assert.equal(repliesIn(world.prompts[0]), 2, "nothing is lost");
	world.script = () => ({ name: "end", arguments: { reason: "Read" } });
	await news("the third reply");
	assert.equal(world.prompts.length, 41);
	assert.equal(repliesIn(world.prompts.at(-1)), 3);
	assert.deepEqual(world.ends, [`session:${work}|limited`, `session:${work}|decided`]);
}
console.log("ok a shared session that cannot write yet, and one that never ends its turn");
// Stand-ins for a model that never comes to an end. Each also runs with a stop of the process in the middle.
// The news costs at most this many requests. The one that a stop interrupted counts, and it reached the model.
for (const { label, answer, most, stopped, end, reason } of [
	{
		label: "only writes words",
		answer: { words: "I will think about it." },
		most: 2,
		// One continuation. Pi retries an interrupted provider request in place.
		stopped: 3,
		end: "failed",
		reason: "The turn ended without a decision.",
	},
	{
		label: "always calls a tool",
		answer: { name: "practices", arguments: {} },
		most: 40,
		stopped: 40,
		end: "limited",
		reason: "The turn used too many steps.",
	},
] as const) {
	for (const stops of [false, true]) {
		await using world = new World(facts);
		const asked = stops ? stopped : most;
		world.script = () => (stops && world.prompts.length === 2 ? "stop" : answer);
		await world.open();
		world.db.reply("pr1", "a reply", "t9");
		await world.settled(`the end of the news, ${label}`, work);
		await delay(alarm);
		const own = () => world.prompts.filter(({ owner }) => owner === `session:${work}`).length;
		assert.equal(own(), asked, label);
		assert.deepEqual(world.ends, [`session:${work}|${end}`]);
		assert.deepEqual(world.unfinished, [`pr1: ${reason}`]);
		await world.restart();
		await delay(alarm);
		assert.equal(own(), asked, "a restart does not start it again");
		world.script = () => ({ name: "end", arguments: { reason: "Read" } });
		world.db.reply("pr1", "another reply", "t9");
		await world.until("the next news", () => world.ends.length === 2);
		assert.equal(own(), asked + 1);
		assert.equal(repliesIn(world.prompts.at(-1)), 2, "nothing is lost");
	}
	console.log(`ok a model that ${label}, also over a restart`);
}
{
	await using world = new World(facts);
	world.script = () => (world.prompts.length === 2 ? "stop" : "fail");
	await world.open();
	world.db.reply("pr1", "a reply", "t9");
	await world.until("the failed turn", () => world.ends.length === 1);
	await delay(alarm);
	// The next of its four turns starts after a minute. `conversations.test.ts` counts all of them.
	assert.equal(world.prompts.length, 5, "one request and four retries including the interruption");
	assert.deepEqual(world.unfinished, []);
}
console.log("ok a model that fails each time waits before it is asked again, also over a restart");
{
	await using world = new World(facts);
	// The process stops each time while the model answers, more often than a turn has tries.
	world.script = () =>
		world.prompts.length <= 4 ? "stop" : { name: "reply", arguments: { text: "Yes." } };
	await world.open();
	await accepted(world.say("7", "Is this fine?"));
	await world.settled("the answer after the stops", world.personal("7"));
	const answers = await world.answers("7");
	assert.deepEqual(answers, ["Yes."]);
	assert.deepEqual(world.ends, [`session:${world.personal("7")}|decided`]);
}
console.log("ok a question outlives four stops of the process");
{
	await using world = new World(facts);
	const step = { name: "practices", arguments: {} };
	let second = "";
	world.script = ({ results }) => {
		if (world.prompts.length === 20) {
			world.db.reply("pr1", "during the turn", "t9");
		}
		second = results[1] ?? second;
		return step;
	};
	await world.open();
	world.db.reply("pr1", "a reply", "t9");
	await world.until("both limits", () => world.ends.length === 2, 60);
	await delay(alarm);
	assert.equal(world.prompts.length, 80, "news during a turn has a count of its own");
	assert.match(second, /Do not make the call again/u);
}
console.log("ok news that arrives during a turn does not give that turn more requests");
{
	await using world = new World(facts);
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
	await world.settled("the answer after a refusal", world.personal("7"));
	assert.match(answers[0] ?? "", /^Refused \(invalid\)\. Nothing was done\./u);
	assert.equal(world.calls.filter(({ op }) => op === "quiet").length, 1, "it is not sent again");
	const { tools } = z
		.object({ tools: z.array(z.object({ function: z.object({ name: z.string() }) })) })
		.parse(JSON.parse(world.prompts[0]?.raw ?? ""));
	const offered = new Set(tools.map((tool) => tool.function.name));
	assert.ok(offered.has("quiet") && offered.has("take"));
	assert.ok(!offered.has("send"));
	assert.doesNotMatch(world.prompts[0]?.raw ?? "", /use send/u);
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
	await world.settled("the answer about an item that is not there", world.personal("7"));
	assert.ok(world.calls.some(({ op }) => op === "spoken"));
	world.script = () => ({ name: "reply", arguments: { text: "Yes." } });
	await accepted(world.say("7", "And now?"));
	await world.settled("the answer to the next question", world.personal("7"));
	const answers = await world.answers("7");
	assert.equal(answers.at(-1), "Yes.");
}
console.log("ok a model that names an item that is not there");

const turns = z.object({
	content: z.array(
		z.object({
			text: z.string(),
			turnStatus: z.string().optional(),
			turnError: z.string().optional(),
		}),
	),
});
const count = (world: World, name: string) => world.calls.filter(({ op }) => op === name).length;
for (const op of ["model", "reserve"] as const) {
	await using world = new World(facts);
	const address = world.personal("7");
	world.script = () => ({ name: "reply", arguments: { text: "Yes." } });
	world.unbound = op;
	await world.open();
	await accepted(world.say("7", "Is this fine?"));
	await world.until("model not assigned", () => count(world, op) === 1);
	await world.settled("the question waits", address);
	await world.restart();
	const resume = { owner: { kind: "session", address }, op: "resume", generation: 1 };
	const unauthorized = await world.post(address, "control", "resume", resume, "7");
	assert.equal(unauthorized.ok, false);
	await delay(1200);
	assert.deepEqual(world.ends, []);
	assert.equal(count(world, op), 1);
	assert.equal(count(world, "dispatch"), 0);
	world.unbound = undefined;
	await accepted(world.post(address, "control", "resume", resume));
	await world.settled("the answer after model assignment", address);
	assert.deepEqual(await world.answers("7"), ["Yes."]);
	assert.deepEqual(world.ends, [`session:${address}|decided`]);
}
console.log("ok personal questions wait for model assignment across restart");
for (const paused of ["reserve", "dispatch"] as const) {
	await using world = new World(facts);
	const personal = world.personal("7");
	world.script = () => ({ name: "reply", arguments: { text: "Yes." } });
	await world.open();
	world.paused = paused;
	await accepted(world.say("7", "Is this fine?"));
	await world.settled("the stopped turn", personal);
	await delay(alarm);
	assert.equal(count(world, paused), 1, "the refused call is not repeated");
	const page = turns.parse(
		await world.inspect(
			personal,
			{ op: "timeline", section: "page", conversation: "main", size: 10 },
			"7",
		),
	);
	assert.deepEqual(
		page.content.map(({ text, turnStatus, turnError }) => [text, turnStatus, turnError]),
		[
			[
				"Is this fine?",
				"STOPPED",
				"Hephaestus is paused on this instance. An instance admin stopped it. Ask again later.",
			],
		],
	);
	world.paused = undefined;
	await delay(alarm);
	assert.equal(world.prompts.length, 0, "the question is not asked again after the release");
	await accepted(world.say("7", "And now?"));
	await world.settled("the answer to a new question", personal);
	assert.deepEqual(await world.answers("7"), ["Yes."]);
	assert.equal(world.prompts.length, 1);
}
console.log("ok an emergency stop ends the turn of a personal session, and nothing repeats it");
{
	await using world = new World(facts);
	world.script = () => ({ name: "end", arguments: { reason: "Read" } });
	await world.open();
	world.paused = "reserve";
	const news = (text: string) => {
		world.db.reply("pr1", text, "t9");
		world.db.wakes.push({ session: work, why: text });
	};
	// More news than a turn has requests: the refusals use none of them.
	for (let n = 1; n <= 45; n += 1) {
		news(`reply ${String(n)}`);
		// News that arrives before the end of the refused turn waits with it.
		await world.until("the refusal", () => world.ends.length === n);
	}
	assert.equal(world.prompts.length, 0);
	await delay(alarm);
	assert.equal(count(world, "reserve"), 45, "the refused call is not repeated at once");
	world.paused = undefined;
	news("the last reply");
	await world.until("the news after the release", () => world.prompts.length === 1);
	await world.settled("the end of the turn", work);
	assert.equal(repliesIn(world.prompts[0]), 46, "nothing is lost");
	assert.deepEqual(world.ends, [
		...Array.from({ length: 45 }, () => `session:${work}|stopped`),
		`session:${work}|decided`,
	]);
}
console.log("ok an emergency stop keeps the news of a shared session, and costs it no request");
{
	await using world = new World(facts);
	world.script = ({ results }) =>
		results.length === 0
			? { name: "leave", arguments: { entry: "p1|7|work", reason: "It is small." } }
			: { words: "I left it out." };
	await world.open();
	world.db.reviewStarted("pr1", "r1 started");
	world.db.reviewCompleted("pr1", "r1", "A", [
		{ problem: "p1", people: ["7"], state: "open", text: "The name is long.", names: ["name"] },
	]);
	await world.until("the shared session decided", () => world.ends.length > 0);
	await world.settled("the end of the turn", work);
	const own = world.prompts.filter(({ owner }) => owner === `session:${work}`);
	assert.equal(own.length, 2, "a turn that decided and forgot to end is not tried again");
	assert.ok(world.ends.includes(`session:${work}|decided`));
}
console.log("ok a shared session that decided and then only wrote words has ended its turn");
{
	await using world = new World(facts);
	const personal = world.personal("7");
	await world.open();
	world.refuses.add("model");
	await accepted(world.say("7", "Is this fine?"));
	await world.until("the failed turn", async () => {
		const page = turns.parse(
			await world.inspect(
				personal,
				{ op: "timeline", section: "page", conversation: "main", size: 10 },
				"7",
			),
		);
		return page.content[0]?.turnError === "Hephaestus cannot answer here now.";
	});
	const before = count(world, "model");
	await delay(alarm);
	assert.equal(count(world, "model"), before, "the refused call is not repeated at once");
	world.refuses.clear();
	world.script = () => ({ name: "reply", arguments: { text: "Yes." } });
	await accepted(world.say("7", "And now?"));
	await world.settled("the answer to a new question", personal);
	assert.deepEqual(await world.answers("7"), ["Yes."]);
}
console.log("ok a session whose model is refused again and again tells the person");
{
	await using world = new World(facts);
	const session = world.personal("7");
	world.script = ({ results }) => {
		switch (results.length) {
			case 0: {
				return { name: "quiet", arguments: { until: "2027-02-31" } };
			}
			case 1: {
				return { name: "quiet", arguments: { until: "2027-03-01" } };
			}
			case 2: {
				return { name: "quiet", arguments: {} };
			}
			default: {
				return { name: "reply", arguments: { text: results.join(" ") } };
			}
		}
	};
	await world.open();
	await accepted(world.say("7", "Pause feedback, then resume."));
	await world.settled("the pause and its reversal", session);
	assert.equal(world.calls.filter(({ op }) => op === "quiet").length, 2);
	const answers = await world.answers("7");
	assert.match(answers[0] ?? "", /Give a date.*paused until 2027-03-01.*resumed/u);
}
