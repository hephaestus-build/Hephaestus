import assert from "node:assert/strict";
import test from "node:test";

import {
	ask,
	assertAnswersFirst,
	assertNoInternalTerm,
	skip,
	TERMS,
	TURN_MS,
	turn,
} from "./harness.ts";

/** T7: one next step, so no list of steps. */
function assertOneStep(text: string) {
	assert.doesNotMatch(text, /(?:^|\s)(?:2\.|2\)|Second,|Secondly,)\s/u, `lists steps: ${text}`);
}

void test("T1, T7: the oracle rejects a question first, two questions and a list", () => {
	assert.throws(() => assertAnswersFirst("Three days is rough. What did you try? Why?"));
	assert.throws(() => assertAnswersFirst("What approaches did you try?"));
	assert.throws(() => assertOneStep("1. Run it alone. 2. Reset the clock."));
	assertAnswersFirst("Run the test alone 50 times. Does it fail alone?");
	assertOneStep("Run the test alone 50 times. Does it fail alone?");
});

for (const where of ["app", "Slack"] as const) {
	void test(
		`T1, T7 (${where}): a developer who is stuck gets a next step before any question`,
		{ skip, timeout: TURN_MS },
		async () => {
			const reply = await ask(
				`t1-stuck-${where}`,
				turn(
					"I've been stuck on a flaky test for three days. It fails about one run in ten.",
					where,
				),
			);
			assertAnswersFirst(reply.text);
			assertOneStep(reply.text);
			assertNoInternalTerm(TERMS, reply.text);
		},
	);
}
