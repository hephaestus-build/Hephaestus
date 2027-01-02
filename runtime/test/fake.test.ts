import assert from "node:assert/strict";
import test from "node:test";

import type { Address, Ref } from "#src/mentoring/sessions/together/forms.ts";
import {
	inboxText,
	personText,
	pictureText,
	unsaidText,
} from "#src/mentoring/sessions/together/render.ts";
import { Database, type Facts } from "./fake.ts";
import * as protocol from "./protocol.ts";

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
const work7: Address = "shared:pr-7";
const mayas: Address = "personal:team/maya";
const jonas: Address = "personal:team/jonas";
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

await test("the review of an item: what each session gets, and what stays with one person", () => {
	const db = new Database(facts());
	review(db);
	assert.deepEqual(
		[...new Set(db.takeWakes().map((wake) => wake.session))].toSorted(),
		[jonas, mayas, work7].toSorted(),
	);
	const plan = db.call("look", { session: work7, matter: pr7 }).item;
	assert.deepEqual(
		plan?.entries.map((entry) => entry.key),
		["P1|maya|work"],
	);
	// The shared session does not learn that a problem for Jonas only exists.
	const shared = () =>
		[
			inboxText(db.call("inbox", { session: work7 })),
			pictureText(db.call("look", { session: work7, matter: pr7 })),
			personText(db.call("person", { session: work7, item: "pr-7", person: "jonas" })),
		].join("\n");
	const before = shared();
	assert.doesNotMatch(before, /P2|private|personal/u);
	assert.equal(
		JSON.stringify(db.call("look", { session: work7, matter: pr7 })).includes("review comments"),
		false,
	);

	// Only the personal session of the person takes it, and gets the evidence.
	assert.equal(
		db.call("take", { item: "pr-7", personal: mayas, token: "t0", entries: ["P2|jonas|private"] })
			.ok,
		false,
	);
	const taken = db.call("take", {
		item: "pr-7",
		personal: jonas,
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
		personal: jonas,
		token: "t1",
		outcome: "said",
		text: "Reasons.",
	});
	// Nothing that the shared session reads changed, so it cannot know that somebody talked in private.
	assert.equal(shared(), before);
	// The shared session says P1 on the work. Maya answers. The result is withdrawn after that.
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
	// A personal session gets a turn only for what is about its person: here Maya's reaction and her result.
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
	// Jonas's personal session still reads all of it with its next turn.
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

await test("a person leaves: nothing waits for Hephaestus", () => {
	const db = new Database(facts());
	review(db);
	db.erase("maya");

	assert.equal(db.items.get("pr-7")?.entries["P1|maya|private"]?.state, "closed");
});

await test("an erased person's words are in no row", () => {
	const db = new Database(facts());
	review(db);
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
		JSON.stringify(db.call("person", { session: work7, item: "pr-7", person: "maya" }));
	assert.match(rows(), /SECRET reaction/u);
	db.erase("maya");
	assert.doesNotMatch(rows(), /SECRET/u);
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
	const settle = (person: string) => db.settle({ item: "pr-7", key: "w2", person, sent: false });
	assert.partialDeepStrictEqual(settle("tom"), { ok: false, reason: "notYours" });
	// Jonas has feedback on the item and is not its author. Ada is an admin.
	assert.partialDeepStrictEqual(settle("jonas"), { ok: false, reason: "notYours" });
	assert.equal(settle("ada").ok, true);
	assert.equal(say("w5").ok, true);
	assert.equal(db.settle({ item: "pr-7", key: "w5", person: "maya", sent: false }).ok, true);
	assert.equal(entry()?.state, "planned");
	db.tool = "takes";
	assert.equal(say("w4").ok, true);
	db.settle({ item: "pr-7", key: "w4", person: "maya", sent: false });
	assert.equal(entry()?.state, "said");
	assert.equal(db.items.get("pr-7")?.intents.w4?.state, "confirmed");
	assert.equal(db.comments.length, 1);
});

const tell = (db: Database, key: string, covers: string[], item = "pr-7") =>
	db.call("say", {
		item,
		key,
		by: `shared:${item}`,
		kind: "tell",
		covers,
		dependsOn: [],
		seen: db.items.get(item)?.n ?? 0,
		text: `About ${covers.join(" ")}`,
		words: Object.fromEntries(covers.map((entry) => [entry, entry])),
		action: { name: "comment", input: { text: `About ${covers.join(" ")}` } },
	});

await test("private feedback leaves the work open and a person can ask about a comment", () => {
	const db = new Database(facts());
	review(db);
	const take = (entry: string, more: { asked?: true } = {}) =>
		db.call("take", { item: "pr-7", personal: mayas, token: "m1", entries: [entry], ...more });
	assert.equal(tell(db, "w1", ["P1|maya|work"]).ok, true);
	assert.partialDeepStrictEqual(take("P1|maya|private"), { ok: false, reason: "told" });
	assert.equal(take("P1|maya|private", { asked: true }).ok, true);

	const other = new Database(facts());
	review(other);
	other.call("take", {
		item: "pr-7",
		personal: mayas,
		token: "m1",
		entries: ["P1|maya|private"],
	});
	other.call("spoken", {
		item: "pr-7",
		personal: mayas,
		token: "m1",
		outcome: "said",
		text: "The retry has no test.",
	});
	assert.equal(tell(other, "w2", ["P1|maya|work"]).ok, true);
});

await test("not now: every session holds back until the day, and something serious still goes out", () => {
	const db = new Database(facts());
	db.reviewCompleted("pr-7", "review-1", "A", [
		{ problem: "P1", people: ["maya"], state: "open", text: "A name" },
		{ problem: "P2", people: ["maya"], state: "open", text: "Deletes all rows", serious: true },
	]);
	db.takeWakes();
	db.call("quiet", { key: "q1", personal: mayas, until: "2027-01-04" });
	assert.ok(db.takeWakes().some((wake) => wake.session === work7));
	// The shared session learns that the point waits. Who asked for it, and until when, stays in private.
	const shared = [
		inboxText(db.call("inbox", { session: work7 })),
		pictureText(db.call("look", { session: work7, matter: pr7 })),
		personText(db.call("person", { session: work7, item: "pr-7", person: "maya" })),
	].join("\n");
	assert.match(
		shared,
		/P1\|maya\|work: for maya on the work, planned \(it cannot be said here now: it waits/u,
	);
	assert.doesNotMatch(shared, /quiet:|want|2027-01-04|personal:/u);
	assert.partialDeepStrictEqual(tell(db, "w1", ["P1|maya|work"]), {
		ok: false,
		reason: "notAllowed",
	});
	assert.match(
		pictureText(db.call("look", { session: work7, matter: pr7 })),
		/P2\|maya\|work: for maya on the work, planned \(serious/u,
	);
	// Her own personal session holds back too, unless she asks.
	const taken = (more: { asked?: true }) =>
		db.call("take", {
			item: "pr-7",
			personal: mayas,
			token: "m1",
			entries: ["P1|maya|private"],
			...more,
		});
	assert.partialDeepStrictEqual(taken({}), { ok: false, reason: "quiet" });
	assert.equal(taken({ asked: true }).ok, true);
	db.call("spoken", {
		item: "pr-7",
		personal: mayas,
		token: "m1",
		outcome: "said",
		text: "The retry has no test.",
	});
	// A talk in private leaves the serious point open on the work, and the shared session decides.
	db.call("take", { item: "pr-7", personal: mayas, token: "m2", entries: ["P2|maya|private"] });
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

await test("a new shared session knows what its author was asked and answered on other work", () => {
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
		db.call("person", { session: "shared:pr-9", item: "pr-9", person: "maya" }).asked,
		[],
	);
	assert.match(
		personText(onPr7),
		/Do not ask again what they answered\n- "About P9.*Yes, on purpose/u,
	);
	// Tom reads the document and cannot open the pull request.
	assert.deepEqual(
		db.call("person", { session: "shared:doc-3", item: "doc-3", person: "maya" }).asked,
		[],
	);
});
