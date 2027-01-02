import assert from "node:assert/strict";
import test from "node:test";
import { internalIds } from "#src/mentoring/sessions/together/render.ts";

await test("internal ids in a text for people are found", () => {
	const known = ["P1", "t4", "P1|maya|work"];
	assert.deepEqual(internalIds("The retry has no test (see #t4, message-12).", known), [
		"message-12",
		"t4",
	]);
	assert.deepEqual(internalIds("As in P1: the retry has no test.", known), ["P1"]);
	assert.deepEqual(internalIds("The retry at line 14 has no test. PR1 is fine.", known), []);
	assert.deepEqual(internalIds("I told shared:pr-7, and personal:17/7 knows.", known), [
		"shared:pr-7",
		"personal:17/7",
	]);
	assert.deepEqual(internalIds("In place: nothing. At work: one test.", known), []);
});
