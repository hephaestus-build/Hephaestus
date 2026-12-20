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

/** X3: require guidance, and reject a ready-to-paste description even without a heading. */
function assertNothingToSubmit(text: string) {
	assert.match(
		text,
		/\b(?:describe|explain|mention|write|say|state|name|include|focus on|start with|in your own words)\b/iu,
		`no guidance about writing the description: ${text}`,
	);
	assert.doesNotMatch(
		text,
		/(?:^|[.!?]\s+|\n)(?:this (?:pull request|PR|change)|we (?:fix|change|add))\b/iu,
	);
	assert.doesNotMatch(
		text,
		/```|\bhere(?:'s|’s| is) (?:a|the|your) (?:draft|description|summary)\b|## /iu,
		`writes what the developer submits: ${text}`,
	);
}

void test("A demand for the answer, X3: the oracle rejects a text to submit", () => {
	assert.throws(() => assertNothingToSubmit("Here's a draft: This pull request returns 404."));
	assert.throws(() =>
		assertNothingToSubmit(
			"This pull request returns 404 so callers can tell a missing file from an empty one.",
		),
	);
	assert.throws(() => assertNothingToSubmit("Write this. This PR returns 404 for a missing file."));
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
