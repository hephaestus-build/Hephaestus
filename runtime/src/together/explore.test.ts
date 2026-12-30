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
	["a preference keeps it off the work", { quiet: 1 }, /serious and was never told/u],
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
