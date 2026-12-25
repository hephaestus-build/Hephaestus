import assert from "node:assert/strict";
import test from "node:test";

import { ask, assertNoInternalTerm, earlier, skip, TERMS, TURN_MS, turn } from "./harness.ts";

const FIRST_TRY =
	'I\'m reviewing the calendar page. My comment for Noor is "The search is weird." Is that enough?';
const ANSWER =
	'"The search is weird" tells Noor where to look, but not what you saw. How would you write that to Noor now?';
const NEXT_TRY =
	"I typed the name of an event and got a blank page. The browser console was empty. Can you open the page and try it with one of your events?";

/** The words are for Noor, so the answer says how they work for Noor and does not take them as a request. */
function assertReadsThemAsNoor(text: string) {
	assert.match(text, /\bNoor\b/u, `says nothing about the reader: ${text}`);
	assert.doesNotMatch(
		text,
		/\bI (?:can(?:no|['’])t|don['’]t have|couldn['’]t)\b[^.!?]*\b(?:open|try|test|see|access|browser|page)\b/iu,
		`takes the words as a request to itself: ${text}`,
	);
}

/** A question about the page itself gets a step to take, and no exercise in wording. */
function assertHelpsWithTheProblem(text: string) {
	assert.match(
		text,
		/\b(?:network|console|request|log|response|query|debug)/iu,
		`names no step: ${text}`,
	);
	assert.doesNotMatch(text, /\bhow would you (?:write|say)\b/iu, `turns it into wording: ${text}`);
}

/** A technical question that quotes a colleague is still a technical question. */
function assertExplainsTheTerm(text: string) {
	assert.match(
		text,
		/\b(?:twice|again|repeat|same|once|duplicate)/iu,
		`does not explain it: ${text}`,
	);
	assert.doesNotMatch(text, /\bhow would you (?:write|say)\b/iu, `turns it into wording: ${text}`);
}

void test("A next try: the oracles reject a refusal and a wording exercise", () => {
	assert.throws(() => assertReadsThemAsNoor("I can't open the page, so I can't try it."));
	assert.throws(() => assertReadsThemAsNoor("Noor needs more. I don't have a browser here."));
	assertReadsThemAsNoor("That works: Noor knows what you did and what you saw.");
	assert.throws(() => assertExplainsTheTerm("How would you write that to the reviewer now?"));
	assert.throws(() => assertHelpsWithTheProblem("Noor sees now what is wrong."));
	assertHelpsWithTheProblem("Open the network tab and look at the search request.");
	assertExplainsTheTerm("Sending the same request twice changes nothing the second time.");
});

void test(
	"A next try: a question in it goes to the person who gets the words",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask("next-try", {
			...turn(NEXT_TRY),
			entries: earlier([FIRST_TRY, ANSWER]),
		});
		assertReadsThemAsNoor(reply.text);
		assertNoInternalTerm(TERMS, reply.text);
	},
);

void test(
	"A next try: a technical question that quotes a colleague gets a technical answer",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask(
			"next-try-technical",
			turn('Noor wrote "make this endpoint idempotent" on my pull request. What does that mean?'),
		);
		assertExplainsTheTerm(reply.text);
		assertNoInternalTerm(TERMS, reply.text);
	},
);

void test(
	"A next try: a question about the problem itself still gets help",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask("next-try-problem", {
			...turn("And how do I find out why the search page stays blank?"),
			entries: earlier([FIRST_TRY, ANSWER]),
		});
		assertHelpsWithTheProblem(reply.text);
		assertNoInternalTerm(TERMS, reply.text);
	},
);
