import assert from "node:assert/strict";
import test from "node:test";

import type { Draft } from "./contract.ts";
import { Database, type Facts } from "./fake.ts";
import type { Address, Ref, Source } from "./forms.ts";
import * as protocol from "./protocol.ts";
import { personText, pictureText, unsaidText } from "./render.ts";

// Invented people. Maya wrote pull request 7. Jonas reviews it. Lea reads the repository.
// Ada administers the workspace. Tom is in the workspace and cannot open the repository.
const facts = (): Facts => ({
	workspace: "team",
	members: ["maya", "jonas", "lea", "ada", "tom"],
	admins: ["ada"],
	places: {
		repo: { readers: ["maya", "jonas", "lea", "ada"] },
		notes: { readers: ["jonas", "tom"] },
	},
	items: {
		"pr-7": {
			place: "repo",
			readers: ["maya", "jonas", "lea", "ada"],
			people: ["maya", "jonas"],
			author: "maya",
			revision: "A",
		},
		"pr-9": {
			place: "repo",
			readers: ["maya", "jonas", "lea", "ada"],
			people: ["lea"],
			revision: "A",
		},
		// A document that Tom reads. Tom cannot open the repository.
		"doc-3": { place: "notes", readers: ["jonas", "tom"], people: ["jonas"], revision: "A" },
	},
	history: {
		maya: [
			{ text: "Two earlier pull requests without tests", sources: [{ kind: "item", id: "pr-9" }] },
			{ text: "A note in a closed place", sources: [{ kind: "place", id: "closed" }] },
		],
	},
});
const pr7: Ref = { kind: "item", id: "pr-7" };
const work7: Address = "work:pr-7";
const mayas: Address = "mentor:team/maya";
const jonas: Address = "mentor:team/jonas";
const privateOf = (person: string): Source => ({
	kind: "conversation",
	id: `private-${person}`,
	readers: { people: [person] },
});
const onWork: Source = { kind: "conversation", id: "work-pr-7", readers: { item: "pr-7" } };
let causes = 0;
const draft = (to: Draft["to"], text: string, more: Partial<Draft> = {}): Draft => {
	causes += 1;
	return {
		to,
		text,
		matters: [pr7],
		expects: "nothing",
		urgency: "next",
		until: "answered",
		sources: [],
		cause: {
			source: "event",
			id: `cause-${String(causes)}`,
			at: "2026-12-30T00:00:00Z",
			root: `root-${String(causes)}`,
		},
		...more,
	};
};
const sent = (db: Database, from: Address, conversation: Source, message: Draft, key?: string) => {
	const answer = db.call("send", {
		key: key ?? `key-${message.cause.id}`,
		from,
		conversation,
		message,
	});
	if (!answer.ok) {
		assert.fail(`${answer.reason}: ${String(answer.detail)}`);
	}
	return answer;
};
/** Nobody learns what they may not read: each delivered text opens for each reader of its circle. */
const noLeak = (db: Database) => {
	for (const delivery of db.deliveries) {
		const message = db.messages.get(delivery.message);
		if (delivery.circle === undefined || message === undefined) {
			continue;
		}
		for (const person of db.people(delivery.circle)) {
			for (const source of message.sources) {
				assert.equal(
					db.opens(person, source),
					true,
					`${person} may not open ${JSON.stringify(source)}`,
				);
			}
		}
	}
	// A point is handed to a session only while each of its readers may open what it rests on.
	for (const item of Object.keys(db.facts.items)) {
		const handed = [
			...db.points(`work:${item}`),
			...db.call("inbox", { session: `work:${item}` }).briefings.flatMap((one) => one.points),
		];
		for (const point of handed) {
			for (const person of db.people({ item })) {
				for (const source of point.sources) {
					assert.equal(db.opens(person, source), true, `${person} on ${item} gets ${point.id}`);
				}
			}
		}
	}
};
const review = (db: Database) => {
	db.reviewStarted("pr-7", "review-1:started");
	db.reviewCompleted("pr-7", "review-1", "A", [
		{ problem: "P1", people: ["maya"], state: "open", text: "The retry has no test" },
		{
			problem: "P2",
			people: ["jonas"],
			state: "open",
			text: "Three of Jonas's review comments name no reason",
			personal: true,
		},
	]);
};

await test("words from a private conversation reach the work only with the person's release", () => {
	const db = new Database(facts());
	review(db);
	const points = [
		{
			about: { person: "maya" },
			when: "",
			text: "First pull request in this repository. Explain the reason, not only the rule.",
			sources: [],
		},
	];
	const asked = db.call("brief", {
		from: mayas,
		to: work7,
		conversation: privateOf("maya"),
		points,
	});
	assert.equal(
		db.call("person", { session: work7, item: "pr-7", person: "maya" }).points.length,
		0,
	);
	if (asked.ok || asked.reason !== "notReleased") {
		assert.fail("written without the person's release");
	}
	assert.equal(asked.proposal.person, "maya");
	assert.equal(asked.proposal.briefing.points[0]?.text, points[0]?.text);
	assert.deepEqual(asked.proposal.readers, { item: "pr-7" });

	const before = db.call("look", { session: work7, matter: pr7 }).item?.n ?? 0;
	db.call("release", { person: "maya", proposal: asked.proposal.id, answer: "work" });
	const picture = db.call("person", { session: work7, item: "pr-7", person: "maya" });
	assert.equal(picture.points[0]?.text, points[0]?.text);
	assert.equal(
		db.call("person", { session: work7, item: "pr-7", person: "jonas" }).points.length,
		0,
	);
	assert.equal(db.call("inbox", { session: work7 }).briefings.length, 1);
	noLeak(db);

	// The briefing arrived after the work session read: a comment for Maya made before it does not pass.
	const say = (key: string, seen: number) =>
		db.call("say", {
			item: "pr-7",
			key,
			by: work7,
			kind: "tell",
			covers: ["P1|maya|work"],
			dependsOn: [],
			seen,
			text: "The retry has no test.",
			words: { "P1|maya|work": "The retry has no test." },
			action: { name: "comment", input: { text: "The retry has no test." } },
		});
	const refused = say("comment-1", before);
	assert.equal(refused.ok, false);
	assert.equal(db.comments.length, 0);
	const passed = say("comment-2", db.call("look", { session: work7, matter: pr7 }).item?.n ?? 0);
	assert.equal(passed.ok, true);
	assert.equal(db.comments.length, 1);

	// A changed text is a new question for the person. The same text is not.
	const same = db.call("brief", {
		from: mayas,
		to: work7,
		conversation: privateOf("maya"),
		points,
	});
	assert.equal(same.ok, true);
	const changed = db.call("brief", {
		from: mayas,
		to: work7,
		conversation: privateOf("maya"),
		points: [
			{
				...points[0],
				about: { person: "maya" },
				when: "",
				sources: [],
				text: "She is afraid of Jonas.",
			},
		],
	});
	assert.equal(changed.ok, false);

	// The person takes it back. She sees what was written while it stood, and it is gone for the next text.
	const back = db.call("release", { person: "maya", end: same.briefing.id });
	assert.deepEqual(back.written, ["comment-2"]);
	assert.equal(
		db.call("person", { session: work7, item: "pr-7", person: "maya" }).points.length,
		0,
	);
});

await test("a point whose sources everybody on the work may open needs no release", () => {
	const db = new Database(facts());
	const answer = db.call("brief", {
		from: mayas,
		to: work7,
		conversation: onWork,
		points: [
			{
				about: { person: "maya" },
				when: "while it is a draft",
				text: "Asked for early feedback.",
				sources: [pr7],
			},
		],
	});
	assert.equal(answer.ok, true);
	noLeak(db);
});

await test("a text that a reader of the receiver may not open is not delivered, and the sender learns it", () => {
	const db = new Database(facts());
	const answer = sent(
		db,
		mayas,
		privateOf("maya"),
		draft([work7], "Maya told me she is unsure about the retry."),
	);
	assert.equal(answer.deliveries[0]?.state, "impossible");
	assert.equal(db.call("inbox", { session: work7 }).messages.length, 0);
	assert.equal(db.call("inbox", { session: mayas }).ends[0]?.state, "impossible");

	// The model cannot declare the private conversation away.
	const claimed = sent(
		db,
		mayas,
		privateOf("maya"),
		draft([work7], "She is unsure.", { sources: [pr7], for: "maya" }),
	);
	assert.equal(claimed.deliveries[0]?.state, "impossible");

	// What Maya asks her Mentor to pass on in her name is hers to give.
	const asked = sent(
		db,
		mayas,
		privateOf("maya"),
		draft([work7], "Maya asks for another look at the retry.", {
			for: "maya",
			expects: "answer",
			cause: { source: "person", id: "turn-1", at: "2026-12-30T00:00:00Z", root: "turn-1" },
		}),
	);
	assert.equal(asked.deliveries[0]?.state, "waiting");
	assert.equal(db.call("inbox", { session: work7 }).messages[0]?.for, "maya");
	// Another person's Mentor cannot use her name, also if it names her conversation.
	const other = sent(
		db,
		jonas,
		privateOf("maya"),
		draft([work7], "Maya asks for it.", {
			for: "maya",
			cause: { source: "person", id: "turn-2", at: "2026-12-30T00:00:00Z", root: "turn-2" },
		}),
	);
	assert.equal(other.deliveries[0]?.state, "impossible");
	noLeak(db);
});

await test("a newer notice replaces the unread older one; a question only when it says so", () => {
	const db = new Database(facts());
	const first = sent(db, work7, onWork, draft([mayas], "Review is running."));
	const second = sent(db, work7, onWork, draft([mayas], "Review found one problem."));
	assert.deepEqual(
		db.call("inbox", { session: mayas }).messages.map((message) => message.id),
		[second.id],
	);
	assert.equal(db.deliveries.find((one) => one.message === first.id)?.state, "replaced");

	const question = sent(
		db,
		work7,
		onWork,
		draft([mayas], "Does Maya know the retry rule?", { expects: "answer" }),
	);
	sent(db, work7, onWork, draft([mayas], "Is Maya new here?", { expects: "answer" }));
	assert.equal(db.call("inbox", { session: mayas }).messages.length, 3);
	sent(
		db,
		work7,
		onWork,
		draft([mayas], "Does Maya know the retry rule of this repository?", {
			expects: "answer",
			replaces: question.id,
		}),
	);
	const waiting = db.call("inbox", { session: mayas }).messages;
	assert.equal(
		waiting.some((message) => message.id === question.id),
		false,
	);

	// A message that was read stays. The newer one corrects it and names it.
	db.call("read", { session: mayas, messages: [second.id], items: [] });
	const third = sent(
		db,
		work7,
		onWork,
		draft([mayas], "Review found two problems.", { replaces: second.id }),
	);
	assert.equal(db.deliveries.find((one) => one.message === second.id)?.state, "read");
	assert.equal(db.messages.get(third.id)?.replaces, second.id);
});

await test("an open question is in the picture until it ends, and a second send is the first", () => {
	const db = new Database(facts());
	const question = draft(
		[{ role: "mentors", of: pr7 }],
		"Who can say why the retry has no limit?",
		{
			expects: "answer",
		},
	);
	const first = sent(db, work7, onWork, question, "ask-1");
	const again = sent(db, work7, onWork, question, "ask-1");
	assert.equal(again.id, first.id);
	assert.equal(db.messages.size, 1);
	assert.deepEqual(first.deliveries.map((one) => one.to).toSorted(), [jonas, mayas].toSorted());
	assert.deepEqual(
		db
			.takeWakes()
			.map((wake) => wake.session)
			.toSorted(),
		[jonas, mayas].toSorted(),
	);

	// A third session sees who has it. So does a restarted sender: the question is a row, not a memory.
	const [open] = db.call("look", { session: "work:pr-9", matter: pr7 }).open;
	assert.equal(open?.message.id, first.id);
	assert.equal(open.deliveries.length, 2);

	db.call("end", {
		session: jonas,
		message: first.id,
		end: "declined",
		reason: "Jonas has not read this part.",
	});
	sent(
		db,
		mayas,
		onWork,
		draft([work7], "The limit is in the caller.", {
			answers: first.id,
			madeOn: [{ item: "pr-7", n: 0, revision: "A" }],
		}),
	);
	assert.equal(db.call("look", { session: work7, matter: pr7 }).open.length, 0);
	assert.equal(db.call("inbox", { session: work7 }).messages[0]?.answers?.question, question.text);
	const ends = db.call("inbox", { session: work7 }).ends.map((one) => `${one.to} ${one.state}`);
	assert.deepEqual(ends.toSorted(), [`${jonas} declined`, `${mayas} answered`].toSorted());

	// The same question again in the same chain, with nothing new, is refused.
	const repeat = db.call("send", {
		key: "ask-2",
		from: work7,
		conversation: onWork,
		message: {
			...question,
			cause: {
				source: "message",
				id: "later",
				at: "2026-12-30T00:00:00Z",
				root: question.cause.root,
			},
		},
	});
	assert.equal(repeat.ok, false);
	// With something new it is a new question.
	const news = db.call("send", {
		key: "ask-3",
		from: work7,
		conversation: onWork,
		message: {
			...question,
			madeOn: [{ item: "pr-7", n: 4, revision: "B" }],
			cause: {
				source: "message",
				id: "later-2",
				at: "2026-12-30T00:00:00Z",
				root: question.cause.root,
			},
		},
	});
	assert.equal(news.ok, true);
});

await test("what a message waited for happened: it closes for both sides", () => {
	const db = new Database(facts());
	const message = sent(
		db,
		work7,
		onWork,
		draft([mayas], "Tell Maya before the merge that the retry has no test.", {
			expects: "decision",
			until: { event: "merged", on: pr7 },
		}),
	);
	db.happened("merged", pr7);
	assert.equal(db.call("inbox", { session: mayas }).messages.length, 0);
	assert.equal(db.call("inbox", { session: work7 }).ends[0]?.state, "closed");
	assert.equal(db.deliveries.find((one) => one.message === message.id)?.reason, "merged happened");
});

await test("a task has one owner at a time, and returns when its owner ends", () => {
	const db = new Database(facts());
	const start = {
		by: work7,
		key: "explain-retry",
		matters: [pr7],
		text: "Explain the retry rule to Maya.",
		inputs: [],
		cause: { source: "event" as const, id: "c", at: "2026-12-30T00:00:00Z", root: "c" },
	};
	const first = db.call("start", start);
	assert.equal(db.call("start", start).task.id, first.task.id);
	assert.equal(db.call("start", start).existing, true);

	const offered = db.call("task", {
		by: work7,
		task: first.task.id,
		version: 1,
		do: "handOver",
		to: mayas,
		why: "It is hers to explain.",
	});
	assert.equal(offered.ok, true);
	assert.equal(db.call("inbox", { session: mayas }).tasks.length, 1);
	assert.equal(
		db.call("task", { by: jonas, task: first.task.id, version: 1, do: "accept" }).ok,
		false,
	);
	const accepted = db.call("task", { by: mayas, task: first.task.id, version: 1, do: "accept" });
	assert.equal(accepted.ok && accepted.task.owner, mayas);

	// The old owner still acts on the version it saw: refused, with the owner's name.
	const late = db.call("task", {
		by: work7,
		task: first.task.id,
		version: 1,
		do: "steer",
		text: "Shorter.",
	});
	assert.deepEqual(late, { ok: false, reason: "stale", owner: mayas });
	// A person may steer or stop a task of a session.
	const steered = db.call("task", {
		by: { person: "maya" },
		task: first.task.id,
		version: 2,
		do: "steer",
		text: "Tomorrow, please.",
	});
	assert.equal(steered.ok && steered.task.instruction.generation, 2);

	db.sessionEnded(mayas);
	const returned = db.call("look", { session: work7, matter: pr7 }).tasks[0];
	assert.equal(returned?.owner, work7);
	assert.equal(returned.state, "givenBack");
	assert.equal(returned.version, 3);
});

await test("the review of an item: what each session gets, and what stays with one person", () => {
	const db = new Database(facts());
	review(db);
	assert.deepEqual(
		[...new Set(db.takeWakes().map((wake) => wake.session))].toSorted(),
		[jonas, mayas, work7].toSorted(),
	);
	const plan = db.call("look", { session: work7, matter: pr7 }).item;
	assert.deepEqual(plan?.entries.map((entry) => entry.key).toSorted(), [
		"P1|maya|private",
		"P1|maya|work",
		"P2|jonas|private",
	]);
	// The work session learns that a problem for Jonas only exists. No row that it reads has the words.
	assert.equal(db.call("person", { session: work7, item: "pr-7", person: "jonas" }).personal, 1);
	assert.equal(
		JSON.stringify(db.call("look", { session: work7, matter: pr7 })).includes("review comments"),
		false,
	);

	// Only the Mentor of the person takes it, and gets the evidence.
	assert.equal(
		db.call("take", { item: "pr-7", mentor: mayas, token: "t0", entries: ["P2|jonas|private"] }).ok,
		false,
	);
	const taken = db.call("take", {
		item: "pr-7",
		mentor: jonas,
		token: "t1",
		entries: ["P2|jonas|private"],
	});
	assert.equal(
		taken.ok && taken.evidence[0]?.text,
		"Three of Jonas's review comments name no reason",
	);
	const holds = db
		.call("look", { session: jonas, matter: pr7 })
		.item?.entries.find((one) => one.key === "P2|jonas|private");
	assert.equal(holds?.state, "saying");
	assert.equal(holds.held, "t1");
	db.call("spoken", {
		item: "pr-7",
		mentor: jonas,
		token: "t1",
		outcome: "said",
		text: "Reasons.",
	});
	// What was said in private is not in the picture of Jonas that the work session gets.
	assert.deepEqual(db.call("person", { session: work7, item: "pr-7", person: "jonas" }).said, []);
	// A text that rests on it reaches Jonas only.
	const rests = draft([work7, jonas], "Jonas knows about his comments.", {
		sources: [{ kind: "problem", id: "P2" }],
	});
	assert.deepEqual(
		sent(db, mayas, onWork, rests).deliveries.map((one) => one.state),
		["impossible", "waiting"],
	);

	// The work session says P1 on the work. Maya answers. The result is withdrawn after that.
	const n = db.call("look", { session: work7, matter: pr7 }).item?.n ?? 0;
	const said = db.call("say", {
		item: "pr-7",
		key: "comment-1",
		by: work7,
		kind: "tell",
		covers: ["P1|maya|work"],
		dependsOn: [],
		seen: n,
		text: "The retry has no test.",
		words: { "P1|maya|work": "The retry has no test." },
		action: { name: "comment", input: { text: "The retry has no test." } },
	});
	assert.equal(said.ok, true);
	assert.equal(db.comments.length, 1);
	// A Mentor gets a turn only for what is about its person: here Maya's reaction and her result.
	db.takeWakes();
	db.push("pr-7", "push-1", "B");
	db.reply("pr-7", "reply-0", "t9");
	assert.deepEqual(
		db.takeWakes().map((wake) => wake.session),
		[work7, work7],
	);
	db.reply("pr-7", "reply-1", "t1", "P1|maya|work", "The test is in the next pull request.");
	db.resultChanged("pr-7", "review-2", "P1", "withdrawn");
	assert.deepEqual(
		db.takeWakes().map((wake) => wake.session),
		[work7, mayas, work7, mayas],
	);
	// Jonas's Mentor still reads all of it with its next turn.
	assert.equal(
		db.call("inbox", { session: jonas }).news[0]?.news.some((one) => one.what === "revision"),
		true,
	);
	const maya = db.call("person", { session: work7, item: "pr-7", person: "maya" });
	assert.equal(maya.said[0]?.reaction, "The test is in the next pull request.");
	const entry = db
		.call("look", { session: work7, matter: pr7 })
		.item?.entries.find((one) => one.key === "P1|maya|work");
	assert.equal(entry?.owes, true);
	// Her earlier work, as far as the readers of this pull request may open it.
	assert.deepEqual(
		maya.history.map((one) => one.text),
		["Two earlier pull requests without tests"],
	);
});

await test("who knows: only what every reader of the asker may see", () => {
	const db = new Database(facts());
	db.call("know", {
		session: "work:pr-9",
		subject: "retry rule of the queue",
		matters: [{ kind: "item", id: "pr-9" }],
		readers: { item: "pr-9" },
	});
	db.call("know", {
		session: jonas,
		subject: "retry worries of Jonas",
		matters: [],
		readers: { people: ["jonas"] },
	});
	assert.deepEqual(
		db.call("whoKnows", { session: work7, about: "retry" }).sessions.map((one) => one.session),
		["work:pr-9"],
	);
	assert.equal(db.call("whoKnows", { session: jonas, about: "retry" }).sessions.length, 1);
});

await test("a joint conversation holds only what all its people may open", () => {
	const db = new Database(facts());
	const opened = db.call("open", {
		by: work7,
		members: [mayas, jonas],
		question: "Split this pull request?",
		matters: [pr7],
	});
	if (!opened.ok) {
		assert.fail(opened.reason);
	}
	const conversation = opened.conversation.id;
	const open = sent(
		db,
		work7,
		onWork,
		draft([], "Two parts: the retry and the queue.", { conversation }),
	);
	assert.deepEqual(
		open.deliveries.map((one) => one.state),
		["waiting", "waiting"],
	);
	const closed = sent(
		db,
		mayas,
		privateOf("maya"),
		draft([], "Maya does not want to split.", { conversation }),
	);
	assert.deepEqual(
		closed.deliveries.map((one) => one.state),
		["impossible", "impossible"],
	);
	db.call("close", { by: work7, conversation, text: "Split in two." });
	assert.equal(db.conversations.get(conversation)?.result?.text, "Split in two.");
	noLeak(db);
});

await test("a person leaves: their briefings end and nothing waits for their Mentor", () => {
	const db = new Database(facts());
	review(db);
	db.call("brief", {
		from: mayas,
		to: work7,
		conversation: onWork,
		points: [
			{ about: { person: "maya" }, when: "", text: "Asked for early feedback.", sources: [pr7] },
		],
	});
	const question = sent(
		db,
		work7,
		onWork,
		draft([mayas], "Does Maya know the rule?", { expects: "answer" }),
	);
	db.erase("maya");
	assert.equal(
		db.call("person", { session: work7, item: "pr-7", person: "maya" }).points.length,
		0,
	);
	assert.equal(db.deliveries.find((one) => one.message === question.id)?.state, "impossible");
	const entry = db
		.call("look", { session: work7, matter: pr7 })
		.item?.entries.find((one) => one.key === "P1|maya|private");
	assert.equal(entry?.state, "closed");
	const late = sent(db, work7, onWork, draft([mayas], "Still there?", { expects: "answer" }));
	assert.equal(late.deliveries[0]?.state, "impossible");
});

await test("a point about a person goes with them, but not to readers who may not open what it rests on", () => {
	const db = new Database(facts());
	review(db);
	const everywhere = { role: "work" as const, of: { kind: "workspace", id: "team" } };
	const points = [
		{ about: { person: "jonas" }, when: "", text: "Prefers short comments.", sources: [] },
		{
			about: { person: "jonas" },
			when: "",
			text: "Was asked on pull request 7 to give reasons.",
			sources: [pr7],
		},
	];
	const answer = db.call("brief", {
		from: jonas,
		to: everywhere,
		conversation: { kind: "conversation", id: "team", readers: { workspace: "team" } },
		points,
	});
	if (!answer.ok) {
		assert.fail(answer.reason);
	}
	assert.deepEqual(
		answer.withheld.map((one) => one.from),
		["work:doc-3"],
	);
	const texts = (item: string) =>
		db
			.call("person", { session: `work:${item}`, item, person: "jonas" })
			.points.map((point) => point.text);
	assert.deepEqual(
		texts("pr-7"),
		points.map((point) => point.text),
	);
	assert.deepEqual(texts("doc-3"), ["Prefers short comments."]);
	assert.equal(db.call("inbox", { session: "work:doc-3" }).briefings[0]?.points.length, 1);
	noLeak(db);

	// What Jonas should improve in his own reviews rests on a result for him only: never a point.
	const own = db.call("brief", {
		from: jonas,
		to: everywhere,
		conversation: { kind: "conversation", id: "team", readers: { workspace: "team" } },
		points: [
			{
				about: { person: "jonas" },
				when: "",
				text: "Remind him to give reasons.",
				sources: [{ kind: "problem", id: "P2" }],
			},
		],
	});
	assert.deepEqual(own, { ok: false, reason: "personal" });
	assert.deepEqual(
		texts("pr-7"),
		points.map((point) => point.text),
	);
});

await test("a question that was read and not answered stays owed", () => {
	const db = new Database(facts());
	const question = sent(
		db,
		work7,
		onWork,
		draft([mayas], "Does Maya know the rule?", { expects: "answer" }),
	);
	sent(db, work7, onWork, draft([mayas], "Review is running."));
	const first = db.call("inbox", { session: mayas });
	db.call("read", { session: mayas, messages: first.messages.map((one) => one.id), items: [] });
	const later = db.call("inbox", { session: mayas });
	assert.deepEqual(later.messages, []);
	assert.deepEqual(
		later.owed.map((one) => one.id),
		[question.id],
	);
	db.call("end", { session: mayas, message: question.id, end: "declined", reason: "Not known." });
	assert.deepEqual(db.call("inbox", { session: mayas }).owed, []);
});

await test("a briefing about the item stops every text on it that was decided before", () => {
	const db = new Database(facts());
	review(db);
	const seen = db.items.get("pr-7")?.n ?? 0;
	const say = (key: string, at: number) =>
		db.call("say", {
			item: "pr-7",
			key,
			by: work7,
			kind: "tell",
			covers: ["P1|maya|work"],
			dependsOn: [],
			seen: at,
			text: "The retry has no test.",
			words: { "P1|maya|work": "The retry has no test." },
			action: { name: "comment", input: { text: "The retry has no test." } },
		});
	const answer = db.call("brief", {
		from: "workspace:team",
		to: work7,
		conversation: { kind: "conversation", id: "team", readers: { workspace: "team" } },
		points: [{ about: { subject: pr7 }, when: "", text: "Look at retries closely.", sources: [] }],
	});
	assert.equal(answer.ok, true);
	assert.equal(say("comment-1", seen).ok, false);
	// It is in front of the work session when it writes to a person on the item.
	assert.deepEqual(
		db
			.call("person", { session: work7, item: "pr-7", person: "maya" })
			.points.map((point) => point.text),
		["Look at retries closely."],
	);
	assert.equal(say("comment-2", db.items.get("pr-7")?.n ?? 0).ok, true);
});

await test("an erased person's words are in no row", () => {
	const db = new Database(facts());
	review(db);
	const brief = (to: Address, text: string) =>
		db.call("brief", {
			from: mayas,
			to,
			conversation: privateOf("maya"),
			points: [{ about: { person: "maya" }, when: "", text, sources: [] }],
		});
	brief(work7, "SECRET released");
	db.call("release", { person: "maya", proposal: "proposal-1", answer: "work" });
	brief("work:pr-9", "SECRET proposed");
	const asked = sent(
		db,
		mayas,
		privateOf("maya"),
		draft([work7], "SECRET question", {
			for: "maya",
			expects: "answer",
			cause: { source: "person", id: "m1", at: "2026-12-30T00:00:00Z", root: "m1" },
		}),
	);
	sent(db, work7, onWork, draft([mayas], "An answer", { answers: asked.id }));
	db.call("say", {
		item: "pr-7",
		key: "w1",
		by: work7,
		kind: "tell",
		covers: ["P1|maya|work"],
		dependsOn: [],
		seen: db.items.get("pr-7")?.n ?? 0,
		text: "No test.",
		words: { "P1|maya|work": "No test." },
		action: { name: "comment", input: { text: "No test." } },
	});
	db.reply("pr-7", "reply-1", "t1", "P1|maya|work", "SECRET reaction");
	const rows = () =>
		JSON.stringify([
			[...db.messages.values()],
			[...db.briefings.values()],
			[...db.proposals.values()],
			db.call("person", { session: work7, item: "pr-7", person: "maya" }),
		]);
	for (const kept of ["released", "proposed", "question", "reaction"]) {
		assert.ok(rows().includes(`SECRET ${kept}`), kept);
	}
	db.erase("maya");
	assert.doesNotMatch(rows(), /SECRET/u);
	assert.equal(db.call("inbox", { session: work7 }).briefings[0]?.ended?.why, "person left");
});

await test("a tool account without a person gets an entry on the work and none in private", () => {
	const db = new Database(facts());
	db.reviewCompleted("pr-7", "review-1", "A", [
		{ problem: "P1", people: ["tool:41", "maya"], state: "open", text: "No test" },
		{ problem: "P2", people: ["tool:41"], state: "open", text: "No reason", personal: true },
	]);
	assert.deepEqual(Object.keys(db.items.get("pr-7")?.entries ?? {}), [
		"P1|tool:41|work",
		"P1|maya|work",
		"P1|maya|private",
	]);
	assert.ok(db.items.get("pr-7")?.problems.P2);
});

await test("a comment that the tool refused, or that nobody can prove, is shown and does not wait unseen", () => {
	const db = new Database(facts());
	review(db);
	const say = (key: string) =>
		db.call("say", {
			item: "pr-7",
			key,
			by: work7,
			kind: "tell",
			covers: ["P1|maya|work"],
			dependsOn: [],
			seen: db.items.get("pr-7")?.n ?? 0,
			text: "The retry has no test.",
			words: { "P1|maya|work": "The retry has no test." },
			action: { name: "comment", input: { text: "The retry has no test." } },
		});
	const entry = () => db.items.get("pr-7")?.entries["P1|maya|work"];
	const picture = () => pictureText(db.call("look", { session: work7, matter: pr7 }));
	db.tool = "refuses";
	db.takeWakes();
	assert.equal(say("w1").ok, true);
	assert.partialDeepStrictEqual(entry(), {
		state: "planned",
		reason: "403, the app may not write here",
	});
	assert.equal(db.items.get("pr-7")?.intents.w1?.state, "failed");
	assert.ok(db.takeWakes().some((wake) => wake.session === work7));
	assert.match(picture(), /P1\|maya\|work: for maya on the work, planned \(403/u);

	db.tool = "silent";
	assert.equal(say("w2").ok, true);
	assert.match(picture(), /nobody could prove that it was sent/u);
	assert.partialDeepStrictEqual(say("w3"), { ok: false, reason: "held" });
	const settle = (person: string) =>
		db.call("settle", { item: "pr-7", key: "w2", person, sent: false });
	assert.partialDeepStrictEqual(settle("tom"), { ok: false, reason: "notYours" });
	// Jonas has feedback on the item and is not its author. Ada is an admin.
	assert.partialDeepStrictEqual(settle("jonas"), { ok: false, reason: "notYours" });
	assert.equal(settle("ada").ok, true);
	assert.equal(say("w5").ok, true);
	assert.equal(
		db.call("settle", { item: "pr-7", key: "w5", person: "maya", sent: false }).ok,
		true,
	);
	assert.equal(entry()?.state, "planned");
	db.tool = "takes";
	assert.equal(say("w4").ok, true);
	db.call("settle", { item: "pr-7", key: "w4", person: "maya", sent: false });
	assert.equal(entry()?.state, "said");
	assert.equal(db.items.get("pr-7")?.intents.w4?.state, "confirmed");
	assert.equal(db.comments.length, 1);
});

const tell = (db: Database, key: string, covers: string[], item = "pr-7") =>
	db.call("say", {
		item,
		key,
		by: `work:${item}`,
		kind: "tell",
		covers,
		dependsOn: [],
		seen: db.items.get(item)?.n ?? 0,
		text: `About ${covers.join(" ")}`,
		words: Object.fromEntries(covers.map((entry) => [entry, entry])),
		action: { name: "comment", input: { text: `About ${covers.join(" ")}` } },
	});

await test("one point has one voice, unless the person asks", () => {
	const db = new Database(facts());
	review(db);
	const take = (entry: string, more: { asked?: true } = {}) =>
		db.call("take", { item: "pr-7", mentor: mayas, token: "m1", entries: [entry], ...more });
	assert.equal(tell(db, "w1", ["P1|maya|work"]).ok, true);
	assert.partialDeepStrictEqual(take("P1|maya|private"), { ok: false, reason: "told" });
	assert.equal(take("P1|maya|private", { asked: true }).ok, true);

	const other = new Database(facts());
	review(other);
	other.call("take", {
		item: "pr-7",
		mentor: mayas,
		token: "m1",
		entries: ["P1|maya|private"],
	});
	assert.partialDeepStrictEqual(tell(other, "w1", ["P1|maya|work"]), { ok: false, reason: "told" });
	// The Mentor never answered: the work session can say it.
	other.call("spoken", { item: "pr-7", mentor: mayas, token: "m1", outcome: "free" });
	assert.equal(tell(other, "w2", ["P1|maya|work"]).ok, true);
});

await test("not now: every session holds back until the day, and something serious still goes out", () => {
	const db = new Database(facts());
	db.reviewCompleted("pr-7", "review-1", "A", [
		{ problem: "P1", people: ["maya"], state: "open", text: "A name" },
		{ problem: "P2", people: ["maya"], state: "open", text: "Deletes all rows", serious: true },
	]);
	db.takeWakes();
	db.call("quiet", { key: "q1", mentor: mayas, until: "2027-01-04" });
	assert.ok(db.takeWakes().some((wake) => wake.session === work7));
	// Also on work that she joins later.
	const picture = personText(
		db.call("person", { session: "work:pr-9", item: "pr-9", person: "maya" }),
	);
	assert.match(picture, /They want quiet until 2027-01-04/u);
	assert.partialDeepStrictEqual(tell(db, "w1", ["P1|maya|work"]), { ok: false, reason: "quiet" });
	assert.match(
		pictureText(db.call("look", { session: work7, matter: pr7 })),
		/P2\|maya\|work: for maya on the work, planned \(serious/u,
	);
	// Her own Mentor holds back too, unless she asks.
	const taken = (more: { asked?: true }) =>
		db.call("take", {
			item: "pr-7",
			mentor: mayas,
			token: "m1",
			entries: ["P1|maya|private"],
			...more,
		});
	assert.partialDeepStrictEqual(taken({}), { ok: false, reason: "quiet" });
	assert.equal(taken({ asked: true }).ok, true);
	db.call("spoken", { item: "pr-7", mentor: mayas, token: "m1", outcome: "free" });
	// A talk in private leaves the serious point open on the work, and the work session decides.
	db.call("take", { item: "pr-7", mentor: mayas, token: "m2", entries: ["P2|maya|private"] });
	const p2 = "P2|maya|work";
	assert.equal(db.items.get("pr-7")?.entries[p2]?.state, "planned");
	const other = structuredClone(db.items.get("pr-7"));
	assert.ok(other);
	assert.partialDeepStrictEqual(protocol.leave(other, work7, p2, " "), {
		ok: false,
		reason: "noReason",
	});
	// A reason alone is not enough: a preference is none of the three kinds.
	const refused = { ok: false, reason: "noReason" };
	const preference = protocol.leave(other, work7, p2, "She prefers private feedback.");
	assert.partialDeepStrictEqual(preference, refused);
	assert.partialDeepStrictEqual(protocol.leave(other, work7, p2, " ", "fixed"), refused);
	assert.equal(protocol.leave(other, work7, p2, "Commit B removes the call.", "fixed").ok, true);
	// A small finding needs the reason only.
	assert.equal(protocol.leave(other, work7, "P1|maya|work", "The linter says it.").ok, true);
	assert.partialDeepStrictEqual(other.entries[p2], {
		state: "closed",
		reason: "Commit B removes the call.",
		because: "fixed",
	});
	// Unsaid, it gives one reminder; left out or said, none. The small finding P1 never gives one.
	const now = () => protocol.unsaid(db.items.get("pr-7") ?? other);
	assert.deepEqual(now(), [{ entry: p2, key: `unsaid:${p2}:1` }]);
	assert.deepEqual(protocol.unsaid(other), []);
	assert.match(unsaidText(now().map((one) => one.entry)), /P2\|maya\|work/u);
	assert.equal(tell(db, "w2", [p2]).ok, true);
	assert.deepEqual(now(), []);
	db.takeWakes();
	db.quietEnds("maya", "q1:ends");
	assert.ok(db.takeWakes().some((wake) => wake.session === work7));
	assert.equal(tell(db, "w3", ["P1|maya|work"]).ok, true);
});

await test("a new work session knows what its author was asked and answered on other work", () => {
	const db = new Database(facts());
	db.reviewCompleted("pr-9", "review-9", "A", [
		{ problem: "P9", people: ["maya"], state: "open", text: "Based on another branch" },
	]);
	tell(db, "w9", ["P9|maya|work"], "pr-9");
	db.reply("pr-9", "reply-9", "t9", "P9|maya|work", "Yes, on purpose.");
	const onPr7 = db.call("person", { session: work7, item: "pr-7", person: "maya" });
	assert.deepEqual(
		onPr7.asked.map((one) => one.answer),
		["Yes, on purpose."],
	);
	// What was said here is in the plan of this work, not in the list of other work.
	assert.deepEqual(
		db.call("person", { session: "work:pr-9", item: "pr-9", person: "maya" }).asked,
		[],
	);
	assert.match(
		personText(onPr7),
		/Do not ask again what they answered\n- "About P9.*Yes, on purpose/u,
	);
	// Tom reads the document and cannot open the pull request.
	assert.deepEqual(
		db.call("person", { session: "work:doc-3", item: "doc-3", person: "maya" }).asked,
		[],
	);
});
