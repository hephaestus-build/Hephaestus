import assert from "node:assert/strict";
import test from "node:test";

import { explore, type Fault, type Scenario } from "./explore.ts";

// The normal pull request: two people, each with a Mentor, and a problem for each in its own
// thread. This file is apart from `explore.test.ts` so that the test runner runs both at once.
const two = { problems: 2, people: 2 } as const;
const holds: Record<string, Scenario> = {
	"one Mentor talks while the work session writes in both threads": {
		...two,
		threads: 2,
		quiet: 1,
		budget: {},
	},
	"both Mentors talk while the work session writes one text": { ...two, budget: {} },
	"a briefing about one of the two changes": {
		...two,
		threads: 2,
		quiet: true,
		budget: { briefing: 1 },
	},
	"the work session crashes between two threads, with a second delivery": {
		...two,
		threads: 2,
		quiet: true,
		budget: { crashWork: 1, again: 1 },
	},
	"one Mentor says wait, the other person's comment is not lost": {
		...two,
		quiet: 1,
		budget: { advise: 1 },
	},
};
// Each of these takes from half a minute to some minutes, so they run only with `TOGETHER_DEEP`
// set. One process for each, chosen with `--test-name-pattern`, runs them at the same time.
const deep: Record<string, Scenario> = {
	"two replies": { ...two, threads: 2, quiet: true, budget: { reply: 2 } },
	"a push": { ...two, threads: 2, quiet: true, budget: { push: 1 } },
	"a result withdrawn": { ...two, threads: 2, quiet: true, budget: { withdraw: 1 } },
	"a reply and a changed briefing": {
		...two,
		threads: 2,
		quiet: true,
		budget: { reply: 1, briefing: 1 },
	},
	"a Mentor that crashes": { ...two, budget: { crashMentor: 1 } },
	"a Mentor that ends for good": { ...two, budget: { die: 1 } },
	"both Mentors talk, both threads": { ...two, threads: 2, budget: {} },
};
for (const [name, scenario] of Object.entries({
	...holds,
	...(process.env.TOGETHER_DEEP === undefined ? {} : deep),
})) {
	await test(`every order holds for two people: ${name}`, () => {
		const found = explore(scenario);
		assert.equal(found.broken, undefined, JSON.stringify(found.broken, null, 1));
		assert.ok(found.rests > 0);
	});
}

const faults: [Fault, Scenario["budget"], RegExp][] = [
	["no door", { briefing: 1 }, /sent on an outdated state/u],
	["no claim", { crashWork: 1 }, /said twice on the work/u],
	["no reminder", { advise: 1 }, /waits forever/u],
];
for (const [fault, budget, sentence] of faults) {
	await test(`a protocol with ${fault} is found with two people`, () => {
		const found = explore({ ...two, threads: 2, quiet: true, budget, fault });
		assert.match(found.broken?.sentence ?? "held", sentence);
	});
}
