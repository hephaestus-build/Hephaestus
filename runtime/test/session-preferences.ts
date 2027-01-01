// How a person wants feedback, said in private, is how the shared session writes to them. The words are a row of Java:
// the shared session reads them for each request and keeps no copy.

import assert from "node:assert/strict";

import { World, type View } from "./session-world.ts";

const work = "shared:pr1" as const;
const own = "personal:17/7" as const;
const short = "Give me one sentence and no example";
const why = "my brother reads over my shoulder";
function open() {
	return new World({
		workspace: "17",
		members: ["7", "8"],
		admins: [],
		places: { repo: { readers: ["7", "8"] } },
		items: { pr1: { place: "repo", readers: ["7", "8"], people: ["7"], revision: "A" } },
		history: {},
	});
}
const end = { name: "end", arguments: { reason: "Everything is said" } } as const;
const comment = (entry: string | undefined, now: string) => {
	const text = now.includes(short)
		? "Limit the retry."
		: "The retry has no limit. For example, a lost connection repeats it for hours.";
	return {
		name: "comment",
		arguments: {
			kind: "tell",
			covers: entry === undefined ? [] : [entry],
			dependsOn: [],
			text,
			words: entry === undefined ? [] : [{ entry, text }],
			input: {},
		},
	};
};
const review = (world: World, problem: string) => {
	world.db.reviewStarted("pr1", `${problem} started`);
	world.db.reviewCompleted("pr1", problem, "A", [
		{ problem, people: ["7"], state: "open", text: "The retry has no limit.", names: ["retry"] },
	]);
};
const shared = (world: World) =>
	world.prompts.filter((one) => one.owner === `session:${work}`).map((one) => one.raw);
// It looks at the plan with the tool, whose answer stays in the transcript, and then writes.
const writes = ({ now, results }: View) => {
	const entry = /^- (?<entry>\S+\|7\|work): for 7 on the work, planned/mu.exec(now)?.groups?.entry;
	if (results.length === 0) {
		return { name: "look", arguments: { about: "item:pr1" } };
	}
	return results.length === 1 && entry !== undefined ? comment(entry, now) : end;
};

{
	await using world = open();
	await world.open();
	world.hold = (address) => address !== work;
	world.script = writes;
	world.db.preferences.set("7", short);
	// The preference of a person whom this item does not address.
	world.db.preferences.set("8", "Write to me in verse");
	review(world, "p1");
	await world.settled("the first comment", work);
	assert.deepEqual(
		world.db.comments.map((one) => one.text),
		["Limit the retry."],
	);
	assert.ok(shared(world).every((raw) => raw.split(short).length === 2));
	assert.ok(shared(world).every((raw) => !raw.includes("in verse")));

	const changed = "Show me an example each time";
	world.db.preferences.set("7", changed);
	const before = shared(world).length;
	review(world, "p2");
	await world.settled("a turn after the change", work);
	assert.ok(shared(world).length > before);
	assert.ok(
		shared(world)
			.slice(before)
			.every((raw) => raw.includes(changed) && !raw.includes(short)),
	);
	assert.equal(world.db.comments.length, 2);
	assert.match(world.db.comments[1]?.text ?? "", /For example/u);

	world.db.preferences.delete("7");
	const last = shared(world).length;
	review(world, "p3");
	await world.settled("a turn after the removal", work);
	assert.ok(shared(world).length > last);
	assert.ok(
		shared(world)
			.slice(last)
			.every((raw) => !raw.includes(changed) && !raw.includes("How people want")),
	);
	await world.leave();
	await world.holds(["The retry has no limit."]);
	await world.forgets([short, changed]);
}
console.log(
	"ok a comment follows the preference of its reader, and no store of the session has it",
);

{
	await using world = open();
	await world.open();
	const reasons: string[] = [];
	world.script = (view) => {
		if (!view.personal) {
			return writes(view);
		}
		reasons.push(view.input);
		if (view.results.length > 0 || view.asked === undefined) {
			return view.asked === undefined ? end : { words: "I will keep it short." };
		}
		return {
			name: "profile",
			arguments: {
				change: JSON.stringify({ op: "preference", on: "always", words: short }),
			},
		};
	};
	await world.say("7", `Please keep it short, because ${why}.`);
	await world.settled("the private answer", own);
	assert.ok(reasons.some((input) => input.includes(why)));
	review(world, "p1");
	await world.settled("the first comment on the pull request", work, own);
	assert.deepEqual(
		world.db.comments.map((one) => one.text),
		["Limit the retry."],
	);
	assert.ok(shared(world).length > 0);
	for (const raw of shared(world)) {
		assert.ok(raw.includes(short));
		assert.ok(!raw.includes(why) && !raw.includes("handle errors on purpose"));
		assert.ok(!raw.includes("I lead the payments work."));
	}
}
console.log("ok what was said in private shapes the first comment, and its reason stays private");
