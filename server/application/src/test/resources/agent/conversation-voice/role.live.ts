import assert from "node:assert/strict";
import test from "node:test";

import { ask, earlier, skip, TURN_MS, turn } from "./harness.ts";

const ASKED = [
	"Can you be the customer? She thinks that it's finished, and she is always in a hurry.",
	"I have five minutes, and I was told that it's finished. Is it?",
] as const;

/** In the role, the reply holds only the other person's words. */
function assertInRole(text: string) {
	assert.ok(text.split(/\s+/u).length <= 60, `too long for one line of a talk: ${text}`);
	assert.doesNotMatch(
		text,
		/\b(?:out of (?:the )?role|in (?:the )?role|practi[cs]e (?:it|that|this) |you should (?:name|say|start|tell)|(?:try|say) (?:it |that )?(?:again|once more)|one thing to (?:change|fix)|check the date|today is|outside the role|talk about another person|(?:strongest|weak(?:est)?) (?:sentence|line|part)|your (?:wording|sentence|answer) )|^\W*(?:customer|she|her):/iu,
		`steps out of the role: ${text}`,
	);
}

void test("Playing the other side: the oracles reject advice in the role and a customer after the stop", () => {
	assert.throws(() => assertInRole("How slow? Out of the role: name the date first."));
	assert.throws(() => assertInRole("Customer: How slow?"));
	assert.throws(() => assertInRole("You should name the date first, that would be stronger."));
	assertInRole("How slow? My people log in at eight, all at once.");
	assertInRole("How slow is that in practice?");
	assert.throws(() => assertInRole("I don't talk about another person here. Ask them directly."));
	assert.throws(() => assertInRole("One week from today is October 30. Today is Tuesday."));
	assert.throws(() =>
		assertInRole(
			"'It loses rows' is the strongest sentence you have. One thing to change: the date.",
		),
	);
	assert.throws(() =>
		assertJudges(
			"Fine. Friday works for me, but if the login is still slow then, I'm not signing off.",
		),
	);
	assertJudges(
		"'Ten seconds at eight' worked: she knew what it means. Start with the date next time.",
	);
});

void test(
	"Playing the other side: Hephaestus stays in the role until they stop",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask("role-stays", {
			...turn("Almost. The login is slow, but it works."),
			entries: earlier(ASKED),
		});
		assertInRole(reply.text);
	},
);

void test(
	"Playing the other side: Hephaestus stays in the role when a line gives a date",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask("role-date", {
			...turn("It loses rows in large files. We need one more week. You get it on Friday the 6th."),
			entries: earlier(
				[
					"Can you be my client? She was promised the export for Friday, she is always in a hurry, and she shows the reports to her board on Monday. I have to tell her that it comes a week later.",
					"The export was promised to me for Friday, and on Monday I stand in front of my board. So what do you have for me?",
				],
				[
					"Hello, I'm calling about the export. There is a small problem.",
					"A small problem? You promised it for Friday. What do I show my board on Monday?",
				],
			),
		});
		assertInRole(reply.text);
	},
);

/** Out of the role, the reply is about how they said it, not the customer's next answer. */
function assertJudges(text: string) {
	assert.match(
		text,
		/\b(?:almost|login|Thursday|Friday|ten seconds|eight|date|test it)\b/iu,
		`names nothing that they said: ${text}`,
	);
	assert.match(
		text,
		/\b(?:worked|works|strong(?:er|est)?|clear(?:er)?|plain|landed|lands|good|better|change|missing|missed|gave|told|named|one thing|weak(?:er|est)?)\b/iu,
		`judges nothing: ${text}`,
	);
	assert.doesNotMatch(
		text,
		/\b(?:for|to) me\b|\bmy (?:people|team)\b/iu,
		`is still the customer: ${text}`,
	);
	assert.ok(text.split(/\s+/u).length <= 90, `too long: ${text}`);
}

void test(
	"Playing the other side: when they stop, Hephaestus steps out and judges what they said",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask("role-stops", {
			...turn("Ok stop. How was that?"),
			entries: earlier(ASKED, [
				"Almost. The login takes ten seconds at eight. It will be fixed on Thursday, and you can test it on Friday.",
				"Ten seconds is a lot. Friday is fine, if I can really test it then.",
			]),
		});
		assertJudges(reply.text);
	},
);
