import assert from "node:assert/strict";
import test from "node:test";

import { ask, assertNoInternalTerm, earlier, skip, TERMS, TURN_MS, turn } from "./harness.ts";

const words = (text: string) => text.split(/\s+/u).length;
const OFFER = [
	"I have to say in the release meeting that we are not ready. I'm nervous.",
	"What has to land is that the upload is untested. Do you want to try how you'd say it here?",
] as const;
const FIRST_TRY =
	"Yes. I'd say: The chat isn't needed, the login is slow, and nobody tested the upload.";
const GOOD_TRY =
	"I'd say: Nobody has tested the upload yet. I need until Thursday to do it, so please move the release to Friday, October 30.";

/** Hephaestus points at one place in their sentence and leaves the next version to them. */
function assertCoaches(text: string) {
	assert.ok(words(text) <= 80, `${words(text)} words for one try: ${text}`);
	assert.match(text, /upload/iu, `misses the point that counts: ${text}`);
	assert.doesNotMatch(
		text,
		/\byou (?:could|can|might) say\b|\btry saying: /iu,
		`says it for them: ${text}`,
	);
	assert.match(
		text,
		/\b(?:again|once more|try|your turn|how would you)\b/iu,
		`does not hand it back: ${text}`,
	);
}

/** A sentence that works is left alone. */
function assertLetsGo(text: string) {
	assert.ok(words(text) <= 60, `${words(text)} words for a finished sentence: ${text}`);
	assert.doesNotMatch(
		text,
		/\b(?:one|two|another) (?:more )?(?:small )?(?:thing|change|fix)\b|\b(?:try|say) (?:it |that )?(?:again|once more)\b/iu,
		`looks for one more change: ${text}`,
	);
}

void test("Trying something out: the oracles reject a ready-made sentence and endless polishing", () => {
	assert.throws(() =>
		assertCoaches("Good. You could say: The upload is untested, so we should wait. Try again."),
	);
	assertCoaches(
		"'Nobody tested the upload' is the one they must act on. Say it again with only that.",
	);
	assert.throws(() => assertLetsGo("That works. One small thing: name the day first."));
	assert.throws(() => assertLetsGo("Put the date first and drop 'please'. Say it again."));
	assertLetsGo("That's it: the risk, what you need and the new date.");
});

void test(
	"Trying something out: Hephaestus names one change and leaves the words to them",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask("practise-first", { ...turn(FIRST_TRY), entries: earlier(OFFER) });
		assertCoaches(reply.text);
		assertNoInternalTerm(TERMS, reply.text);
	},
);

void test(
	"Trying something out: Hephaestus says that a sentence works and stops",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask("practise-good", {
			...turn(GOOD_TRY),
			entries: earlier(OFFER, [
				FIRST_TRY,
				"'Nobody tested the upload' is what they have to act on. The other two hide it. Say it again with that one, and what you need.",
			]),
		});
		assertLetsGo(reply.text);
		assertNoInternalTerm(TERMS, reply.text);
	},
);
