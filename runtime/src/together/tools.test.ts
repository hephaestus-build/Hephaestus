import assert from "node:assert/strict";
import test from "node:test";

import { Database } from "./fake.ts";
import type { Address, Source } from "./forms.ts";
import { inboxText, internalIds, isEmpty, personText, readOf } from "./render.ts";
import { mentorOnly, type Seat, together } from "./tools.ts";

// One turn of a session, as the session class would give it to the tools.
interface Turn {
	conversation: Source;
	turn: string;
	person?: true;
}
const database = () =>
	new Database({
		workspace: "team",
		members: ["maya", "jonas", "lea"],
		admins: ["lea"],
		places: { repo: { readers: ["maya", "jonas", "lea"] } },
		items: {
			"pr-7": {
				place: "repo",
				readers: ["maya", "jonas", "lea"],
				people: ["maya", "jonas"],
				revision: "A",
			},
		},
		history: {},
	});
/** What each turn keeps of its writes: the key and the answer. */
const answers = new Map<string, object>();
function seat(db: Database, session: Address): Seat<Turn> {
	return {
		session,
		conversation: async (turn) => turn.conversation,
		cause: async (turn) => ({
			source: turn.person === true ? "person" : "event",
			id: turn.turn,
			at: "2026-12-30T00:00:00Z",
			root: turn.turn,
		}),
		key: async (turn, operation, request) =>
			`${session}|${turn.turn}|${operation}|${JSON.stringify(request)}`,
		done: async (_turn, key, answer) => {
			answers.set(key, answer);
		},
		seen: async () => {
			const item = db.items.get("pr-7");
			return item === undefined ? undefined : { n: item.n, revision: item.revision };
		},
		call: async (op, request) => db.call(op, request),
	};
}
const work7: Address = "work:pr-7";
const mayas: Address = "mentor:team/maya";
const onWork: Turn = {
	conversation: { kind: "conversation", id: "work-pr-7", readers: { item: "pr-7" } },
	turn: "w1",
};
const withMaya: Turn = {
	conversation: { kind: "conversation", id: "private-maya", readers: { people: ["maya"] } },
	turn: "m1",
};
/** What a woken session gives its model, and the `read` after the turn. */
const wake = (db: Database, session: Address) => {
	const inbox = db.call("inbox", { session });
	return { text: inboxText(inbox, session), done: () => db.call("read", readOf(session, inbox)) };
};

await test("two sessions: a question, its answer, and nothing left unread", async () => {
	const db = database();
	const work = together(seat(db, work7));
	const mentor = together(seat(db, mayas));

	const question = {
		to: ["mentors of item:pr-7"],
		about: ["item:pr-7"],
		text: "Does the author know why a retry needs a limit?",
		expects: "answer" as const,
	};
	const asked = await work.send.run(question, onWork);
	// The same call again in the same turn is the first: a kill between the call and its answer sends nothing twice.
	assert.equal(await work.send.run(question, onWork), asked);
	assert.equal(db.messages.size, 1);
	assert.equal([...answers.keys()].filter((key) => key.startsWith("work:pr-7|w1|send|")).length, 1);
	assert.match(
		asked,
		/^Sent as message-1\. mentor:team\/maya: delivered mentor:team\/jonas: delivered/u,
	);
	assert.match(asked, /Open questions and requests/u);
	// The message names the state of the item that its sender had read.
	assert.deepEqual(db.messages.get("message-1")?.madeOn, [{ item: "pr-7", n: 0, revision: "A" }]);
	// Only a receiver can answer it.
	assert.match(
		await work.send.run(
			{ about: ["item:pr-7"], text: "Yes.", expects: "nothing", answers: "message-1" },
			onWork,
		),
		/^Refused: no such message for this session/u,
	);
	assert.deepEqual(
		db.takeWakes().map((one) => one.session),
		["mentor:team/maya", "mentor:team/jonas"],
	);

	const first = wake(db, mayas);
	assert.match(first.text, /message-1 from work:pr-7, on item:pr-7\. Expects an answer\./u);
	assert.match(first.text, /"Does the author know why a retry needs a limit\?"/u);
	// Killed before `read`: the same input again.
	assert.equal(wake(db, mayas).text, first.text);

	const answered = await mentor.send.run(
		{
			about: ["item:pr-7"],
			text: "Yes. She asked about it last week.",
			expects: "nothing",
			answers: "message-1",
		},
		{ ...withMaya, conversation: onWork.conversation },
	);
	assert.match(answered, /work:pr-7: delivered/u);
	first.done();
	assert.equal(isEmpty(db.call("inbox", { session: mayas })), true);

	const back = wake(db, work7);
	assert.match(
		back.text,
		/It answers your message-1: "Does the author know why a retry needs a limit\?"/u,
	);
	assert.match(back.text, /message-1 to mentor:team\/maya: answered/u);
	back.done();
	assert.equal(isEmpty(db.call("inbox", { session: work7 })), true);
	// The other Mentor still has it: the question is open for a session that looks.
	assert.match(
		await work.look.run({ about: "item:pr-7" }, onWork),
		/Open with mentor:team\/jonas \(waiting\)/u,
	);
});

await test("an answer with a wrong id can be corrected; the same question again cannot", async () => {
	const db = database();
	const work = together<Turn>({
		...seat(db, work7),
		cause: async (turn) => ({
			source: "event",
			id: turn.turn,
			at: "2026-12-30T00:00:00Z",
			root: "one event",
		}),
	});
	const ask = async (turn: string, answered?: string) =>
		work.send.run(
			{
				to: [mayas],
				about: ["item:pr-7"],
				text: "Is it known?",
				expects: "answer",
				...(answered === undefined ? {} : { answers: answered }),
			},
			{ ...onWork, turn },
		);
	assert.match(await ask("w1", '["message-1"]'), /^Refused: .*Correct it and send again/u);
	assert.match(await ask("w1"), /delivered/u);
	assert.match(await ask("w2"), /^Refused: .*Do not send it again unless something is new/u);
});

await test("private words: not delivered as a message, and a briefing waits for the person", async () => {
	const db = database();
	const mentor = together(seat(db, mayas));
	const told = await mentor.send.run(
		{
			to: ["work:pr-7"],
			about: ["item:pr-7"],
			text: "Maya is unsure about the retry.",
			expects: "nothing",
		},
		withMaya,
	);
	assert.match(told, /work:pr-7: NOT delivered\. a reader of the receiver may not open a source/u);

	const points = [
		{ person: "maya", text: "New to this repository. Give the reason with the rule." },
	];
	const briefed = await mentor.brief.run({ to: "work:pr-7", points }, withMaya);
	assert.match(
		briefed,
		/^Proposed, not written yet\. The person you talk to decides: they see the exact words/u,
	);
	assert.doesNotMatch(
		personText(db.call("person", { session: work7, item: "pr-7", person: "maya" })),
		/New to this/u,
	);

	const [proposal] = db.proposals.values();
	db.call("release", { person: "maya", proposal: proposal?.id ?? "", answer: "work" });
	assert.match(
		wake(db, work7).text,
		/About maya: "New to this repository\. Give the reason with the rule\."/u,
	);
	const picture = personText(db.call("person", { session: work7, item: "pr-7", person: "maya" }));
	assert.match(picture, /What their Mentor asks you to keep in mind\n- "New to this repository/u);
	assert.doesNotMatch(
		personText(db.call("person", { session: work7, item: "pr-7", person: "jonas" })),
		/New to this/u,
	);

	// The same words again need no second question. What Maya asks to pass on in her name is delivered.
	assert.match(
		await mentor.brief.run({ to: "work:pr-7", points }, withMaya),
		/^The briefing is written as version 2/u,
	);
	const passed = await mentor.send.run(
		{
			to: ["work:pr-7"],
			about: ["item:pr-7"],
			text: "Maya asks for another look at the retry.",
			expects: "answer",
			for_person: "maya",
		},
		{ ...withMaya, turn: "m2", person: true },
	);
	assert.match(passed, /work:pr-7: delivered/u);
	assert.match(wake(db, work7).text, /from mentor:team\/maya, in the name of maya/u);
});

await test("a task: started once, offered, accepted, returned", async () => {
	const db = database();
	const work = together(seat(db, work7));
	const mentor = together(seat(db, mayas));
	const start = {
		about: ["item:pr-7"],
		name: "explain-retry",
		text: "Explain the retry rule to Maya.",
	};
	assert.equal(await work.start_task.run(start, onWork), "Started task-1. You own it.");
	// A correction is not a second task beside the one that runs.
	const second = { ...start, name: "explain-retry-shorter", text: "Explain it in two sentences." };
	assert.match(
		await work.start_task.run(second, onWork),
		/^Nothing was started\..*\n- task-1, yours: "Explain the retry rule to Maya\."\n.*call steer/u,
	);
	assert.equal(db.tasks.size, 1);
	assert.equal(
		await work.steer.run({ task: "task-1", text: "Explain it in two sentences." }, onWork),
		"The instruction of task-1 is changed.",
	);
	assert.equal(db.tasks.get("task-1")?.instruction.generation, 2);
	assert.match(
		await work.start_task.run({ ...second, besides: "task-1" }, onWork),
		/^Started task-2/u,
	);
	assert.match(
		await work.start_task.run(start, { ...onWork, turn: "w2" }),
		/already exists as task-1, owned by work:pr-7/u,
	);
	assert.match(
		await mentor.steer.run({ task: "task-1", text: "Shorter." }, withMaya),
		/^Refused: task-1 is not a task of yours/u,
	);

	assert.match(
		await work.hand_over.run(
			{ task: "task-1", to: "mentor:team/maya", why: "It is hers to explain." },
			onWork,
		),
		/offered to mentor:team\/maya/u,
	);
	assert.match(
		wake(db, mayas).text,
		/task-1, of work:pr-7, running: "Explain it in two sentences\."\n {2}Offered to you: It is hers to explain\./u,
	);
	assert.equal(
		await mentor.answer_offer.run({ task: "task-1", accept: true }, withMaya),
		"You own task-1 now.",
	);
	assert.match(await work.steer.run({ task: "task-1", text: "Shorter." }, onWork), /^Refused/u);
	assert.equal(await mentor.give_back.run({ task: "task-1" }, withMaya), "task-1 is returned.");
	assert.match(await work.look.run({ about: "item:pr-7" }, onWork), /task-1, yours, givenBack/u);
});

await test("a task of another session is seen before the same work starts twice, without private words", async () => {
	const db = database();
	const work = together(seat(db, work7));
	const mentor = together(seat(db, mayas));
	const check = { about: ["item:pr-7"], name: "check", text: "Does the retry work?" };
	await work.start_task.run(check, onWork);
	const own = { about: ["item:pr-7"], name: "her-question", text: "SECRET: she is afraid of it." };
	assert.match(
		await mentor.start_task.run(own, withMaya),
		/^Nothing was started\..*\n- task-1, of work:pr-7: "Does the retry work\?"\n.*ask that session/u,
	);
	assert.match(
		await mentor.start_task.run({ ...own, besides: "task-1" }, withMaya),
		/^Started task-2/u,
	);
	const task2 = db.tasks.get("task-2");
	assert.ok(task2);
	task2.result = {
		text: "SECRET result",
		sources: [{ kind: "conversation", id: "private-maya", readers: { people: ["maya"] } }],
	};
	const looked = await work.look.run({ about: "item:pr-7" }, onWork);
	assert.match(looked, /task-2, of mentor:team\/maya, running: \(its words are not for/u);
	const refused = await work.start_task.run({ ...check, name: "again" }, onWork);
	await mentor.hand_over.run({ task: "task-2", to: "work:pr-7", why: "SECRET why" }, withMaya);
	assert.doesNotMatch(looked + refused + wake(db, work7).text, /SECRET/u);
	assert.match(await mentor.look.run({ about: "item:pr-7" }, withMaya), /SECRET: she is afraid/u);
});

await test("a form that is not right is refused in words, and nothing is written", async () => {
	const db = database();
	const work = together(seat(db, work7));
	assert.match(await work.look.run({ about: "the pull request" }, onWork), /^Refused/u);
	const sent = await work.send.run(
		{ to: ["maya"], about: ["item:pr-7"], text: "Hello", expects: "nothing" },
		onWork,
	);
	assert.match(sent, /^Refused/u);
	assert.match(
		await work.brief.run({ to: "work:pr-7", points: [{ text: "No subject." }] }, onWork),
		/^Refused/u,
	);
	assert.equal(db.messages.size, 0);
	assert.equal(db.briefings.size, 0);
});

await test("after a review a Mentor adds nothing in the open without a release", async () => {
	const db = database();
	db.reviewCompleted("pr-7", "review-1", "A", [
		{ problem: "P1", people: ["maya"], state: "open", text: "The retry has no test" },
	]);
	const mentor = mentorOnly(seat(db, mayas));
	const kept = await mentor.advise.run(
		{ item: "pr-7", add: "consider", text: "She had a hard week." },
		withMaya,
	);
	assert.match(kept, /^Not recorded/u);
	assert.equal(
		await mentor.advise.run({ item: "pr-7", add: "nothing" }, withMaya),
		"Recorded. The work session reads it before it writes.",
	);
	assert.match(
		await together(seat(db, work7)).look.run({ about: "item:pr-7" }, onWork),
		/mentor:team\/maya: nothing/u,
	);
});

await test("internal ids in a text for people are found", () => {
	const known = ["P1", "t4", "P1|maya|work"];
	assert.deepEqual(internalIds("The retry has no test (see #t4, message-12).", known), [
		"message-12",
		"t4",
	]);
	assert.deepEqual(internalIds("As in P1: the retry has no test.", known), ["P1"]);
	assert.deepEqual(internalIds("The retry at line 14 has no test. PR1 is fine.", known), []);
	assert.deepEqual(internalIds("I told work:pr-7, and mentor:17/7 knows.", known), [
		"work:pr-7",
		"mentor:17/7",
	]);
	assert.deepEqual(internalIds("In place: nothing. At work: one test.", known), []);
});

await test("a Mentor learns how its person answered, and has one open question at a time", async () => {
	const db = database();
	const mentor = together(seat(db, mayas));
	const points = [{ text: "Ask one question first." }];
	await mentor.brief.run({ to: "work:pr-7", points }, withMaya);
	await mentor.brief.run({ to: "work:pr-7", points }, { ...withMaya, turn: "m2" });
	assert.equal(db.proposals.size, 1);
	// Other words before she answered: she is asked about the newest words only.
	const newer = [{ subject: "item:pr-7", text: "Only the question, nothing else." }];
	await mentor.brief.run({ to: "work:pr-7", points: newer }, withMaya);
	assert.deepEqual(
		[...db.proposals.values()].map((one) => one.state),
		["replaced", "asked"],
	);
	assert.doesNotMatch(wake(db, mayas).text, /How the person answered/u);
	db.call("release", { person: "maya", proposal: "proposal-2", answer: "work" });
	assert.equal(isEmpty(db.call("inbox", { session: mayas })), false);
	const told = wake(db, mayas);
	assert.match(told.text, /Released for this work: "Only the question, nothing else\."/u);
	told.done();
	assert.doesNotMatch(wake(db, mayas).text, /How the person answered/u);

	// A Mentor's point is about its person, also when the model files it under the item.
	const [point] = db.call("person", { session: work7, item: "pr-7", person: "maya" }).points;
	assert.deepEqual(point?.about, { person: "maya" });
	assert.match(
		await mentor.brief.run(
			{ to: "work:pr-7", points: [{ person: "jonas", text: "He is slow." }] },
			withMaya,
		),
		/^Refused.*only about its own person/u,
	);
	await mentor.brief.run({ to: "work:pr-7", points: [{ text: "No jokes." }] }, withMaya);
	db.call("release", { person: "maya", proposal: "proposal-3", answer: "no" });
	assert.match(wake(db, mayas).text, /Not released\. Do not propose the same again: "No jokes\."/u);
});

await test("a Mentor passes on the day of the quiet and nothing else", async () => {
	const db = database();
	const mentor = mentorOnly(seat(db, mayas));
	assert.match(
		await mentor.quiet.run({ until: "until her mother is out of hospital" }, withMaya),
		/^Refused: give the day/u,
	);
	assert.match(await mentor.quiet.run({ until: "2027-01-04" }, withMaya), /holds back until 2027/u);
	const quiet = () =>
		db.call("person", { session: work7, item: "pr-7", person: "maya" }).quietUntil;
	assert.equal(quiet(), "2027-01-04");
	await mentor.quiet.run({}, { ...withMaya, turn: "m2" });
	assert.equal(quiet(), undefined);
});
