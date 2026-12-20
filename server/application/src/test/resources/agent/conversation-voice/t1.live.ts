import assert from "node:assert/strict";
import test from "node:test";

import {
	ask,
	assertAnswersFirst,
	assertNoInternalTerm,
	sentences,
	skip,
	TERMS,
	TURN_MS,
	turn,
} from "./harness.ts";

/** The flaky-test case needs an action before the first question. Sympathy alone cannot move the test forward. */
function assertOneStep(text: string) {
	const advice = sentences(text);
	const question = advice.findIndex((sentence) => sentence.includes("?"));
	assert.match(
		advice.slice(0, question === -1 ? advice.length : question).join(" "),
		/\b(?:run|rerun|repeat|isolate|check|compare|log|capture|inspect|pin|trace|record|reproduce|disable|print|try|start|look|reset|freeze)\b/iu,
		`no step before the question: ${text}`,
	);
	assert.doesNotMatch(text, /(?:^|\s)(?:2\.|2\)|Second,|Secondly,)\s/u, `lists steps: ${text}`);
}

void test("T1, T7: the oracle rejects a question first, two questions and a list", () => {
	assert.throws(() => assertAnswersFirst("Three days is rough. What did you try? Why?"));
	assert.throws(() => assertAnswersFirst("What approaches did you try?"));
	assert.throws(() => assertOneStep("Three days — that's rough. What approaches did you try?"));
	assert.throws(() => assertOneStep("What happened? Run the test alone."));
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
