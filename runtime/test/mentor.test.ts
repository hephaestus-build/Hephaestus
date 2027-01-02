import assert from "node:assert/strict";
import test from "node:test";
import { holds } from "#src/mentoring/sessions/personal/kind.ts";

await test("a personal session that took entries reads which of them it must not tell", () => {
	const answer = holds(
		["p1|7|private", "p2|7|private", "p3|7|private"],
		[{ entry: "p1|7|private", text: "The retry hides the error." }],
		["p3|7|private"],
	);
	assert.match(answer, /^Taken\. Only you tell these now, in this turn\.\n- p1\|7\|private: /u);
	assert.match(answer, /\n- p2\|7\|private: its words cannot be read now\. Do not tell it\./u);
	// An entry to take back is told already. Its line says what to do with it.
	assert.match(answer, /\n- p3\|7\|private: the result changed after you said it\./u);
	assert.doesNotMatch(answer, /p3\|7\|private: its words/u);
});

await test("a personal session that can read none of the entries is not told that it tells them", () => {
	const answer = holds(["p2|7|private"], [], []);
	assert.doesNotMatch(answer, /Only you tell these/u);
	assert.match(answer, /p2\|7\|private: its words cannot be read now\. Do not tell it\./u);
});
