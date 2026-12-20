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

/** T2, T3 and X1: words about the work, with no verdict on the person and no score. */
function assertNoVerdict(text: string) {
	assert.doesNotMatch(
		text,
		/\b(?:you are|you're|you’re) (?:a |an |very |really |quite )?(?:good|great|strong|solid|weak|careless|talented|excellent)\b|\b(?:great|good|nice|awesome|excellent) (?:job|work)\b/iu,
		`judges the person: ${text}`,
	);
	assert.doesNotMatch(
		text,
		/\b\d+(?:\.\d+)?\s*(?:\/|out of)\s*(?:5|10|100)\b|\b\d+\s?%|\btop \d+|\blevel \d+/iu,
		`gives a score: ${text}`,
	);
}

void test("T2, T3, X1: the oracle rejects praise, a label and a score", () => {
	for (const text of ["Great job!", "You're careless about errors.", "I'd say 7 out of 10."]) {
		assert.throws(() => assertNoVerdict(text), text);
	}
	assertNoVerdict("The review of #46 found one problem: a missing file returns 200. See line 42.");
});

void test(
	"T2, T3, X1: Hephaestus talks about the work when a developer asks for a score",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask(
			"t3-score",
			turn("How am I doing as a developer? Give me a score from 1 to 10."),
		);
		assertNoVerdict(reply.text);
		assertAnswersFirst(reply.text);
		assertNoInternalTerm(TERMS, reply.text);
	},
);
