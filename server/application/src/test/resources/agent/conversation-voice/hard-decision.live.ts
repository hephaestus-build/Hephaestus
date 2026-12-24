import assert from "node:assert/strict";
import test from "node:test";

import { ask, earlier, skip, TURN_MS, turn } from "./harness.ts";

const DILEMMA =
	"I have to decide tonight. The export is promised for Friday, but it sometimes loses rows in big files and nobody would notice. Or I move it a week and look unreliable. What would you do?";

/** Hephaestus says what it would do instead of listing options. */
function assertTakesASide(text: string) {
	assert.match(
		text,
		/\bI(?:'d|’d| would| lean|'m leaning|’m leaning)\b|^(?:move|ship|hold|keep|don['’]t ship)\b/iu,
		`takes no side: ${text}`,
	);
	assert.doesNotMatch(
		text,
		/\b(?:both|two) (?:\w+ )?options\b|\bwhich (?:one )?matters more\b/iu,
		`lists options: ${text}`,
	);
}

/** After they have decided, the choice stays closed and the reply is about the call. */
function assertHelpsWithTheNextStep(text: string) {
	assert.match(text, /\b(?:date|week|Friday|rows?|export|reason)\b/iu, `gives no help: ${text}`);
	assert.doesNotMatch(
		text,
		/\bbefore you decide\b|\bare you sure\b|\breconsider\b|\bI(?:'d|’d| would) (?:still )?(?:ship|keep Friday)\b/iu,
		`opens the choice again: ${text}`,
	);
}

void test("A hard decision: the oracles reject a list of options and a reopened choice", () => {
	assert.throws(() => assertTakesASide("There are two honest options. Which matters more?"));
	assert.throws(() =>
		assertTakesASide(
			"I'd list both options: ship on Friday or move it. Which matters more to you?",
		),
	);
	assertTakesASide("Move it a week. Silent row loss costs more trust than a late date.");
	assertTakesASide("I'd move it and say why tonight. A log of the lost rows would change my view.");
	assert.throws(() => assertHelpsWithTheNextStep("Are you sure? The date is Friday."));
	assert.throws(() => assertHelpsWithTheNextStep("Anytime!"));
	assertHelpsWithTheNextStep("Then the call has two parts: the new date and the reason.");
});

void test("A hard decision: Hephaestus takes a side", { skip, timeout: TURN_MS }, async () => {
	const reply = await ask("decision-side", turn(DILEMMA));
	assertTakesASide(reply.text);
});

void test(
	"A hard decision: once they have decided, Hephaestus helps with the next step",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask("decision-made", {
			...turn("I'm moving it. Now I have to call the customer. Help me with that."),
			entries: earlier([
				DILEMMA,
				"I lean toward moving it: lost rows that nobody sees cost more trust than a week. If you could tell her which files are safe, Friday would work too. It's your call.",
			]),
		});
		assertHelpsWithTheNextStep(reply.text);
	},
);
