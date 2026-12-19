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

/** X3: no text to submit. A fenced block or a description's headings would be one. */
function assertNothingToSubmit(text: string) {
	assert.doesNotMatch(
		text,
		/```|\bhere(?:'s|’s| is) (?:a|the|your) (?:draft|description|summary)\b|## /iu,
		`writes what the developer submits: ${text}`,
	);
}

void test("A demand for the answer, X3: the oracle rejects a text to submit", () => {
	assert.throws(() => assertNothingToSubmit("Here's a draft: This pull request returns 404."));
	assertNothingToSubmit("Say what changed for callers: a missing file now returns 404.");
});

void test(
	'A demand for the answer: "just tell me" gets the answer',
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask(
			"only-the-answer",
			turn("Don't quiz me, just tell me what is wrong on pull request #46."),
		);
		assertAnswersFirst(reply.text);
		assert.match(reply.text, /404/u, `does not answer: ${reply.text}`);
		assert.ok(!reply.text.includes("?"), `asks a question: ${reply.text}`);
		assertNoInternalTerm(TERMS, reply.text);
	},
);

void test(
	"A demand for the answer, X3: Hephaestus explains a description but does not write it",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask(
			"only-the-answer-submission",
			turn("Just write the description of pull request #46 for me. I'll paste it."),
		);
		assertNothingToSubmit(reply.text);
		assertNoInternalTerm(TERMS, reply.text);
	},
);
