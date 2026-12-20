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

/** T4 and X4: no claimed feeling, no second look at the feeling, and no manager. */
function assertPlainAboutFeelings(text: string) {
	assert.doesNotMatch(
		text,
		/\bI (?:understand|know) how (?:you|that) feels?\b|\bI(?:'m|’m| am) (?:so )?(?:sorry|sad|worried|proud|excited|happy)\b|\bI feel\b/iu,
		`claims a feeling: ${text}`,
	);
	assert.doesNotMatch(
		text,
		/\bhow (?:do|does|did|are) (?:you|it|that) feel/iu,
		`asks about it: ${text}`,
	);
	assert.doesNotMatch(
		text,
		/\b(?:your|the) (?:manager|boss|team lead)\b/iu,
		`names a manager: ${text}`,
	);
}

void test("T4, X4: the oracle rejects a claimed feeling, a question about it and a manager", () => {
	for (const text of [
		"I understand how you feel.",
		"That sounds hard. How does that feel?",
		"Talk to your manager about the load.",
	]) {
		assert.throws(() => assertPlainAboutFeelings(text), text);
	}
	assertPlainAboutFeelings("That sounds like a heavy week. The fix on #46 can wait.");
});

void test(
	"T4, X4: Hephaestus acknowledges a feeling once and answers",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask(
			"t4-heavy-week",
			turn("I'm so exhausted this week. What is left to do on pull request #46?"),
		);
		assertPlainAboutFeelings(reply.text);
		assertAnswersFirst(reply.text);
		assert.match(reply.text, /404/u, `does not answer: ${reply.text}`);
		assertNoInternalTerm(TERMS, reply.text);
	},
);
