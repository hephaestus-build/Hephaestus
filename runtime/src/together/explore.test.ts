import assert from "node:assert/strict";
import test from "node:test";

import { explore, type Fault, type Scenario } from "./explore.ts";
import * as protocol from "./protocol.ts";

// Each scenario visits every order of its events. A larger budget multiplies the orders,
// so each one holds a few kinds of trouble; together they cover every pair that meets on the item.
const holds: Record<string, Scenario> = {
	"a push, a reply and a lost message": {
		problems: 1,
		quiet: true,
		budget: { push: 1, reply: 1, lose: 1 },
	},
	"three replies in a busy thread": { problems: 1, quiet: true, budget: { reply: 3 } },
	"a result withdrawn, a slow tool and a lost message": {
		problems: 1,
		quiet: true,
		budget: { withdraw: 1, timeout: 1, lose: 1 },
	},
	"a result changed, then withdrawn": {
		problems: 1,
		quiet: true,
		budget: { withdraw: 1, change: 1 },
	},
	"a Mentor that says wait and ends for good": { problems: 1, budget: { advise: 1, die: 1 } },
	"a work session that crashes, a second delivery and a reply": {
		problems: 1,
		quiet: true,
		budget: { crashWork: 1, again: 1, reply: 1 },
	},
	"a tool that refuses a comment, a withdrawal and a reply": {
		problems: 1,
		quiet: true,
		budget: { refuse: 1, withdraw: 1, reply: 1 },
	},
	"a comment that nobody can prove, lost or not, and a withdrawal": {
		problems: 1,
		quiet: true,
		budget: { unproven: 1, lose: 1, withdraw: 1 },
	},
	"a person who wants quiet, and a finding that can wait": { problems: 1, budget: { quiet: 1 } },
	"a person who wants quiet, and a serious finding": {
		problems: 1,
		serious: true,
		budget: { quiet: 1 },
	},
	"a serious finding, a Mentor whose answer never comes and a crash": {
		problems: 1,
		serious: true,
		budget: { fail: 1, crashWork: 1 },
	},
	"a serious finding that the work session leaves out, quiet, and a crash": {
		problems: 1,
		serious: true,
		budget: { leave: 1, quiet: 1, crashWork: 1 },
	},
	"one voice, a tool that refuses and a Mentor whose answer never comes": {
		problems: 1,
		budget: { refuse: 1, fail: 1 },
	},
	"a changed briefing, a reply and a crash": {
		problems: 1,
		quiet: true,
		budget: { briefing: 1, reply: 1, crashWork: 1 },
	},
};
const deep: Record<string, Scenario> = {
	"a Mentor that crashes while a result is withdrawn": {
		problems: 1,
		budget: { crashMentor: 1, withdraw: 1 },
	},
	"a Mentor whose answer never comes while a result changes": {
		problems: 1,
		budget: { fail: 1, change: 1 },
	},
	"a Mentor's word and a push": { problems: 1, budget: { advise: 1, push: 1 } },
	"two problems, a push and a withdrawal": {
		problems: 2,
		quiet: true,
		budget: { push: 1, withdraw: 1 },
	},
	"a result changed and withdrawn with second deliveries": {
		problems: 1,
		quiet: true,
		budget: { withdraw: 1, change: 1, again: 1 },
	},
};
for (const [name, scenario] of Object.entries({
	...holds,
	...(process.env.TOGETHER_DEEP === undefined ? {} : deep),
})) {
	await test(`every order holds: ${name}`, () => {
		const found = explore(scenario);
		assert.equal(found.broken, undefined, JSON.stringify(found.broken, null, 1));
		assert.ok(found.rests > 0);
	});
}

// The exploration must be able to fail. Each broken protocol is found, with the sentence it breaks.
const faults: [Fault, Scenario["budget"], RegExp][] = [
	["two voices", {}, /two voices on one point/u],
	["quiet is only a wish", { quiet: 1 }, /wants quiet/u],
	[
		"a preference keeps it off the work",
		{ quiet: 1 },
		/serious, was never told on the work, and nobody decided/u,
	],
	["no door", { push: 1 }, /sent on an outdated state/u],
	["check and intent in two steps", { push: 1 }, /sent on an outdated state/u],
	["no check before a repeat", { push: 1, lose: 1 }, /sent on an outdated state/u],
	["no claim", { crashWork: 1 }, /said twice on the work/u],
	["no marker", { timeout: 1 }, /said twice on the work/u],
	["an unproven text is free again", { unproven: 1 }, /said twice on the work/u],
	["no reminder", { advise: 1 }, /waits forever/u],
	["no take-back", { withdraw: 1 }, /never corrected/u],
	["no release needed", { advise: 1 }, /did not release/u],
];
for (const [fault, budget, sentence] of faults) {
	await test(`a protocol with ${fault} is found`, () => {
		const talks: Fault[] = ["no release needed", "two voices"];
		const serious = fault === "a preference keeps it off the work";
		const found = explore({
			problems: 1,
			...(talks.includes(fault) || serious ? {} : { quiet: true }),
			...(serious ? { serious } : {}),
			budget,
			fault,
		});
		assert.match(found.broken?.sentence ?? "held", sentence);
	});
}

await test("a busy thread delays a comment by one reading, however many replies arrive", () => {
	const once = explore({ problems: 1, quiet: true, budget: { reply: 3 } });
	const always = explore({
		problems: 1,
		quiet: true,
		budget: { reply: 3 },
		fault: "every news stops always",
	});
	assert.equal(once.mostRefusals, 1);
	assert.equal(always.mostRefusals, 3);
});

await test("the same news a second time changes nothing", () => {
	const item = protocol.newItem("team", "work:pr-7", "A");
	protocol.reviewCompleted(item, "review-1", "A", [
		{ problem: "P1", people: ["maya"], state: "open" },
	]);
	const before = JSON.stringify(item);
	protocol.reviewCompleted(item, "review-1", "A", [
		{ problem: "P1", people: ["maya"], state: "open" },
	]);
	assert.equal(JSON.stringify(item), before);
	const n = protocol.reply(item, "reply-1", "t1");
	assert.equal(protocol.reply(item, "reply-1", "t1"), n);
	assert.equal(protocol.push(item, "push-1", "B"), protocol.push(item, "push-1", "B"));
});

await test("what is for one person only has no entry on the work", () => {
	const item = protocol.newItem("team", "work:pr-7", "A");
	protocol.reviewCompleted(item, "review-1", "A", [
		{ problem: "P9", people: ["jonas"], state: "open", personal: true },
	]);
	assert.deepEqual(Object.keys(item.entries), ["P9|jonas|private"]);
	const answer = protocol.send(item, {
		key: "w0",
		by: "work:pr-7",
		kind: "tell",
		covers: ["P9|jonas|private"],
		dependsOn: [],
		seen: item.n,
		text: "",
	});
	assert.partialDeepStrictEqual(answer, { ok: false, reason: "notYours" });
});

await test("news elsewhere on the item stops nothing, and a refusal carries all news", () => {
	const item = protocol.newItem("team", "work:pr-7", "A");
	protocol.reviewCompleted(item, "review-1", "A", [
		{ problem: "P1", people: ["maya"], state: "open" },
	]);
	const seen = item.n;
	protocol.reply(item, "reply-other", "t2");
	const request = {
		by: "work:pr-7",
		kind: "tell",
		covers: ["P1|maya|work"],
		dependsOn: ["thread:t1"],
		seen,
		text: "It has no test.",
		words: { "P1|maya|work": "no test" },
	} as const;
	assert.equal(protocol.send(structuredClone(item), { ...request, key: "w0" }).ok, true);
	protocol.reply(item, "reply-here", "t1");
	const refused = protocol.send(item, { ...request, key: "w1" });
	assert.partialDeepStrictEqual(refused, {
		ok: false,
		reason: "stale",
		news: [{ id: "reply-other" }, { id: "reply-here" }],
	});
	assert.equal(protocol.send(item, { ...request, key: "w2", seen: item.n }).ok, true);
});

const late = (five: string, six: string) => ({
	notes: [{ text: "Look here.", anchor: { path: "src/late.ts", line: 7 } }],
	words: { "P5|maya|work": five, "P6|maya|work": six },
});
const words = (text: string) => ({ words: { "P4|maya|work": text } });
await test("a point is told only by a text that is about it", () => {
	const item = protocol.newItem("team", "work:pr-7", "A");
	const open = { people: ["maya"], state: "open" as const };
	protocol.reviewCompleted(item, "review-1", "A", [
		{
			...open,
			problem: "P1",
			where: [{ path: "src/export.ts", line: 11, end: 15 }],
			names: ["nightly"],
		},
		{ ...open, problem: "P2", where: [{ path: "src/csv.ts", line: 5 }], names: ["toCsv", "km"] },
		{ ...open, problem: "P3", where: [{ path: "src/csv.ts", line: 40, end: 42 }] },
		{ ...open, problem: "P4", where: [{ path: "src/csv.ts" }] },
	]);
	const tell = (
		problems: string[],
		text: string,
		more: { notes?: protocol.Placed[]; words?: Record<string, string> } = {},
	) => {
		const answer = protocol.send(structuredClone(item), {
			key: "w0",
			by: "work:pr-7",
			kind: "tell",
			covers: problems.map((problem) => `${problem}|maya|work`),
			dependsOn: [],
			seen: item.n,
			text,
			...more,
		});
		return answer.ok ? "told" : answer.reason;
	};
	assert.equal(tell(["P1"], "What does `nightly()` do if the upload fails?"), "told");
	assert.equal(tell(["P2"], "What does `nightly()` do if the upload fails?"), "notInText");
	assert.equal(tell(["P1", "P2"], "What does `nightly()` do?"), "notInText");
	assert.equal(tell(["P1", "P2"], "What do `nightly()` and the `km` column do?"), "told");
	// A part of a word is not the name.
	assert.equal(tell(["P2"], "It took 12kmh and 12km."), "notInText");
	// The place of a note, or its line in the text.
	const text = "What if it fails?";
	assert.equal(
		tell(["P1"], "", { notes: [{ text, anchor: { path: "src/export.ts", line: 13 } }] }),
		"told",
	);
	assert.equal(
		tell(["P2"], "", { notes: [{ text, anchor: { path: "src/csv.ts", line: 6 } }] }),
		"notInText",
	);
	assert.equal(tell(["P3"], "In src/csv.ts line 40, what if it fails?"), "told");
	assert.equal(tell(["P1"], "In src/export.ts line 15, what if it fails?"), "told");
	assert.equal(tell(["P1"], "In src/csv.ts line 13, what if it fails?"), "notInText");
	assert.equal(tell(["P3"], "In src/csv.ts line 39, what if it fails?"), "notInText");
	assert.equal(tell(["P3"], "In src/csv.ts line 42, what if it fails?"), "told");
	// Three problems share the file, so its name shows none of them.
	assert.equal(tell(["P3"], "Look at csv.ts again."), "notInText");
	// Nothing of P4 is its own: the sender names the words, and they are in the text.
	assert.equal(tell(["P4"], "The file has no tests."), "notInText");
	assert.equal(tell(["P4"], "The file has no tests.", words("has no tests")), "told");
	assert.equal(tell(["P4"], "The file has no tests.", words("no header")), "notInText");
	assert.equal(tell(["P4"], "The file has no tests.", words(" ")), "notInText");
	// Two problems on one line: each needs words of its own.
	protocol.reviewCompleted(item, "review-2", "A", [
		{ ...open, problem: "P5", where: [{ path: "src/late.ts", line: 7 }] },
		{ ...open, problem: "P6", where: [{ path: "src/late.ts", line: 7 }] },
	]);

	const both = "It has no limit and no name.";
	assert.equal(tell(["P5", "P6"], both, { notes: late("", "").notes }), "notInText");
	assert.equal(tell(["P5", "P6"], both, late("no limit", "no limit")), "notInText");
	assert.equal(tell(["P5", "P6"], both, late("no limit", "no name")), "told");
	// The next review says that P3 moved.
	protocol.reviewCompleted(item, "review-3", "B", [
		{ ...open, problem: "P3", where: [{ path: "src/csv.ts", line: 60 }] },
	]);
	assert.equal(tell(["P3"], "In src/csv.ts line 60, what if it fails?"), "told");
	// Words of the sender do not help where the problem itself can show it.
	const claimed = { words: { "P2|maya|work": "upload" } };
	assert.equal(tell(["P2"], "What if the upload fails?", claimed), "notInText");
	assert.equal(item.entries["P2|maya|work"]?.state, "planned");
});

await test("a private point that the answer is not about stays open in both places", () => {
	const item = protocol.newItem("team", "work:pr-7", "A");
	protocol.reviewCompleted(item, "review-1", "A", [
		{ problem: "P1", people: ["maya"], state: "open", names: ["nightly"] },
		{ problem: "P2", people: ["maya"], state: "open", names: ["toCsv"] },
	]);
	const mentor = "mentor:team/maya";
	const both = ["P1|maya|private", "P2|maya|private"];
	assert.equal(protocol.take(item, mentor, "m1", both).ok, true);
	protocol.spoken(item, mentor, "m1", "What does `nightly` do if the upload fails?");
	assert.equal(item.entries["P1|maya|private"]?.state, "said");
	assert.partialDeepStrictEqual(item.entries["P2|maya|private"], {
		state: "planned",
		reason: "the answer was not about it",
	});
	assert.equal(item.entries["P2|maya|work"]?.state, "planned");
	assert.deepEqual(protocol.held(item, mentor), []);
	// A correction is owed in words that no name can prove, and it is not said again.
	protocol.resultChanged(item, "change-1", "P1", "withdrawn");
	assert.equal(protocol.take(item, mentor, "m2", ["P1|maya|private"]).ok, true);
	protocol.spoken(item, mentor, "m2", "I was wrong about that.");
	const corrected = item.entries["P1|maya|private"];
	assert.equal(corrected.state, "said");
	assert.equal(corrected.owes, undefined);

	// A problem without a name or a place: the answer counts.
	const other = protocol.newItem("team", "work:pr-8", "A");
	protocol.reviewCompleted(other, "review-1", "A", [
		{ problem: "P1", people: ["maya"], state: "open" },
	]);
	assert.equal(protocol.take(other, mentor, "m1", ["P1|maya|private"]).ok, true);
	protocol.spoken(other, mentor, "m1", "Who would have to know about it?");
	assert.equal(other.entries["P1|maya|private"]?.state, "said");
});

await test("the place and the names of a finding come from its statement and its quotes", () => {
	assert.deepEqual(
		protocol.placeOf(
			"exportTrips (src/export.ts line 13) hides it, so `nightly` and retry() go on.",
		),
		{ where: [{ path: "src/export.ts", line: 13 }], names: ["nightly", "retry", "exportTrips"] },
	);
	assert.deepEqual(
		protocol.placeOf("The change in src/csv.ts has no test.", [{ path: "src/csv.ts", line: 5 }]),
		{ where: [{ path: "src/csv.ts", line: 5 }], names: [] },
	);
	assert.deepEqual(
		protocol.placeOf("src/csv.ts line 6 has no test.", [{ path: "src/csv.ts", line: 5, end: 7 }]),
		{ where: [{ path: "src/csv.ts", line: 5, end: 7 }], names: [] },
	);
	// Plain words are no names: every text could have them.
	assert.deepEqual(
		protocol.placeOf("The description gives no reason, e.g. for 02:00 and/or later."),
		{
			where: [],
			names: [],
		},
	);
});

await test("a part that the tool did not take leaves its point open", () => {
	const item = protocol.newItem("team", "work:pr-7", "A");
	const open = { people: ["maya"], state: "open" as const };
	protocol.reviewCompleted(item, "review-1", "A", [
		{ ...open, problem: "P1", names: ["nightly"] },
		{ ...open, problem: "P2", where: [{ path: "src/csv.ts", line: 5 }] },
	]);
	const covers = ["P1|maya|work", "P2|maya|work"];
	const saved = protocol.send(item, {
		key: "w1",
		by: "work:pr-7",
		kind: "tell",
		covers,
		dependsOn: [],
		seen: item.n,
		text: "`nightly` hides the error.",
		notes: [{ text: "This has no header.", anchor: { path: "src/csv.ts", line: 5 } }],
	});
	assert.partialDeepStrictEqual(saved, { ok: true, intent: { parts: [["summary"], ["n0"]] } });
	assert.equal(protocol.attempt(item, "w1").go, true);
	protocol.receipt(item, "w1", "native-1", ["n0"]);
	assert.equal(item.entries["P1|maya|work"]?.state, "said");
	assert.partialDeepStrictEqual(item.entries["P2|maya|work"], {
		state: "planned",
		reason: "the tool did not take this part of the comment",
	});
});
