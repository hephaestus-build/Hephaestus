import assert from "node:assert/strict";
import test from "node:test";
import { readInput } from "#src/shared/kind.ts";

const input = (given: object) => {
	const read = readInput(JSON.stringify(given));
	assert.ok(read.success);
	return read.input;
};

await test("only a note on a line has a side, because Java refuses a side without a line", () => {
	const { notes = "" } = input({
		text: "Two notes.",
		notes: [
			{ path: "src/a.ts", text: "About the file." },
			{ path: "src/a.ts", line: 3, text: "About a line." },
			{ path: "src/a.ts", line: 4, side: "OLD", text: "About a removed line." },
			{ path: "src/a.ts", side: "OLD", text: "About the file too." },
		],
	});
	assert.deepEqual(JSON.parse(notes), [
		{ path: "src/a.ts", text: "About the file." },
		{ path: "src/a.ts", line: 3, text: "About a line.", side: "NEW" },
		{ path: "src/a.ts", line: 4, text: "About a removed line.", side: "OLD" },
		{ path: "src/a.ts", text: "About the file too." },
	]);
});

await test("an empty list of notes is no input", () => {
	assert.deepEqual(input({ text: "No note.", notes: [] }), { text: "No note." });
});
