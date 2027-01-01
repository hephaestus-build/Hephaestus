import assert from "node:assert/strict";
import test from "node:test";
import { compile } from "@earendil-works/pi-schema";
import { itemId } from "#src/mentoring/sessions/session/tools.ts";
import { parameters } from "#src/platform/runtime/shared/kind.ts";

const comment = {
	name: "comment",
	words: "Write on the work.",
	inputs: [{ name: "place", words: "Where to comment", required: false }],
};
const text = {
	kind: "tell",
	covers: [],
	dependsOn: [],
	words: [],
	text: "Please add a test.",
	input: {},
};
await test("an action accepts only the fields of the current offer", () => {
	const { check } = compile(parameters(comment));
	assert.ok(check(text));
	assert.ok(check({ ...text, input: { place: "file" } }));
	assert.ok(!check({ ...text, input: JSON.stringify({ place: "file" }) }));
	assert.ok(!check({ ...text, input: { target: "other" } }));
	const edit = compile(
		parameters({
			...comment,
			name: "edit",
			inputs: [{ name: "originalKey", words: "The original comment", required: true }],
		}),
	);
	assert.equal(edit.check({ ...text }), false);
	assert.ok(edit.check({ ...text, input: { originalKey: "c" } }));
	assert.ok(!edit.check({ ...text, input: { originalKey: "" } }));
});
await test("notes use the file and line range that Java accepts", () => {
	const { check } = compile(parameters(comment));
	const given = (anchor: object) =>
		check({ ...text, notes: [{ text: "Use a constant.", anchor }] });
	assert.ok(given({ path: "src/a.ts" }));
	assert.ok(given({ path: "src/a.ts", line: 4, end: 6 }));
	assert.ok(!given({ path: "src/a.ts", line: 0 }));
	assert.ok(!given({ path: "src/a.ts", line: 4, side: "OLD" }));
});

await test("source erasure tracks the item across a connection-qualified reference", () => {
	assert.equal(itemId(`item:42:${"a".repeat(64)}`), "42");
	assert.equal(itemId("item:42"), "42");
	assert.equal(itemId("item:42:other"), "42:other");
});
