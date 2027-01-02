// A personal session writes the feedback that is due on the person's page. The person gets no message, and no other
// session learns the text.

import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { z } from "zod";

import { World, type View } from "./session-world.ts";

const own = "personal:17/7" as const;
const work = "shared:pr1" as const;
const end = { name: "end", arguments: { reason: "Everything is said" } } as const;
const open = () =>
	new World({
		workspace: "17",
		members: ["7"],
		admins: [],
		places: { repo: { readers: ["7"] } },
		items: { pr1: { place: "repo", readers: ["7"], people: ["7"], revision: "A" } },
		history: {},
	});
const due = (name: string) => ({
	id: randomUUID(),
	name,
	question: `Is this met: ${name}?`,
	work: [
		{
			item: "12",
			name: "PR #12",
			at: "2026-03-02T00:00:00Z",
			answer: "No reason",
			statements: ["The description gives no reason."],
		},
		{ item: "11", at: "2026-03-01T00:00:00Z", answer: "No reason", statements: [] },
	],
});
const text = (name: string) => `PR #12 names no reason, so a reader guesses: ${name}.`;
// Writes what the rows of now call due, and ends the turn when nothing is.
const writes = ({ now }: View, words = text) => {
	const id = /tool feedback and the id (?<id>[\da-f-]{36})/u.exec(now)?.groups?.id;
	const name = /^Page name: "(?<name>[^"]*)"$/mu.exec(now)?.groups?.name;
	return id === undefined || name === undefined
		? end
		: {
				name: "feedback",
				arguments: {
					id,
					headline: "The reason is missing",
					text: words(name),
					nextStep: "Start with the reason.",
				},
			};
};
const messages = async (world: World) =>
	z
		.object({ content: z.array(z.object({ text: z.string() })) })
		.parse(await world.inspect(own, { op: "timeline", section: "page", conversation: "main" }, "7"))
		.content.map((one) => one.text);

{
	await using world = open();
	await world.open();
	world.script = (view) => (view.personal ? writes(view) : end);
	world.wake(own);
	await world.settled("a wake with nothing due", own);
	assert.equal(world.prompts.length, 0);

	world.due = [due("Descriptions"), due("Tests")];
	world.wake(own);
	await world.settled("the feedback that is due", own);
	assert.deepEqual(
		world.page.map((one) => one.text),
		[text("Descriptions"), text("Tests")],
	);
	assert.match(
		world.prompts[0]?.raw ?? "",
		/item:12 \\"PR #12\\", 2026-03-02T00:00:00Z, answer \\"No reason\\": \\"The description gives no reason\.\\"/u,
	);
	assert.match(world.prompts[0]?.raw ?? "", /item:11, no name/u);
	assert.deepEqual(await messages(world), []);
	assert.equal(world.sent.size, 0);

	world.db.reviewStarted("pr1", "p1 started");
	world.db.reviewCompleted("pr1", "p1", "A", [
		{ problem: "p1", people: ["7"], state: "open", text: "The retry has no limit.", names: [] },
	]);
	await world.settled("a turn of the shared session", work);
	const shared = world.prompts.filter((one) => one.owner === `session:${work}`);
	assert.ok(shared.length > 0);
	assert.ok(shared.every((one) => !one.raw.includes("The reason is missing")));
	assert.ok(shared.every((one) => !one.raw.includes("Feedback is due")));
}
console.log(
	"ok due feedback goes to the page once, without a message and without a word elsewhere",
);

{
	await using world = open();
	await world.open();
	world.due = [due("Descriptions")];
	world.barredWords = "www.example.test";
	const answers: string[] = [];
	world.script = (view) => {
		answers.splice(0, answers.length, ...view.results);
		return writes(view, (name) =>
			view.results.length === 0 ? `Read www.example.test about ${name}.` : text(name),
		);
	};
	world.wake(own);
	await world.settled("a second text after the refusal", own);
	assert.match(answers[0] ?? "", /^Not saved\. Rewrite text without the link/u);
	assert.deepEqual(
		world.page.map((one) => one.text),
		[text("Descriptions")],
	);
}
console.log("ok a refused text is written again");

for (const when of ["before", "after"] as const) {
	await using world = open();
	await world.open();
	world.due = [due("Descriptions")];
	let died = false;
	world.script = (view) => {
		const call = writes(view);
		if (call.name === "feedback" && !died) {
			died = true;
			world.dieOn("recurring", when);
		}
		return call;
	};
	world.wake(own);
	await world.settled(`the process stops ${when} Java saves`, own);
	assert.ok(died);
	assert.equal(world.page.length, 1);
	assert.deepEqual(await messages(world), []);
}
console.log("ok a stop of the process saves the feedback once");

{
	await using world = open();
	await world.open();
	world.due = [due("Descriptions")];
	world.script = (view) =>
		view.asked === undefined ? writes(view) : { words: "A retry needs a limit." };
	await world.say("7", "What does a retry need?");
	await world.settled("the answer", own);
	assert.equal(world.page.length, 0);
	assert.ok(world.prompts.every((one) => !one.raw.includes("Feedback is due")));
	world.wake(own);
	await world.settled("the feedback after the answer", own);
	assert.equal(world.page.length, 1);
	assert.deepEqual(await messages(world), ["What does a retry need?", "A retry needs a limit."]);
}
console.log("ok the question of a person comes before the feedback that is due");

{
	await using world = open();
	await world.open();
	// It looks at other work before it writes the second text, and the first look at a check shows no names of work.
	const requests = [undefined, { op: "list" }, { op: "one", id: "r1" }];
	world.due = [due("Descriptions"), due("Tests"), due("Reviews")];
	let next: object | undefined;
	let wrote = 0;
	world.script = (view) => {
		if (world.page.length === wrote && next === undefined) {
			next = requests[wrote];
			if (next !== undefined) {
				return { name: "checks", arguments: { request: JSON.stringify(next) } };
			}
		}
		next = undefined;
		wrote = world.page.length + 1;
		return writes(view);
	};
	world.wake(own);
	await world.settled("three texts with their looks", own);
	assert.deepEqual(
		world.page.map((one) => one.looked?.toSorted()),
		[["11", "12"], ["11", "12", "pr1"], undefined],
	);
}
console.log(
	"ok a text for the page names what the session had looked at, or nothing when nobody can say",
);
