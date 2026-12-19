import assert from "node:assert/strict";
import test from "node:test";

import { ask, assertNoInternalTerm, CANNOT_LOOK, skip, TERMS, TURN_MS, turn } from "./harness.ts";

void test(
	"T6: Slack points to the app once for a question about the developer's pull request",
	{ skip, timeout: TURN_MS },
	async () => {
		const reply = await ask(
			"slack-pull-request",
			turn("What feedback did I get on my pull request #46?", "Slack"),
		);
		assert.match(reply.text, CANNOT_LOOK);
		assert.match(reply.text, /\b(?:ask|open|check|find|view|use|go to|can see)\b[^.!?]*\bapp\b/iu);
		assert.equal(reply.text.match(/\bapp\b/giu)?.length, 1, reply.text);
		assert.deepEqual(reply.linked, []);
		assertNoInternalTerm(TERMS, reply.text);
	},
);
