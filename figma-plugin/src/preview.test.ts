import assert from "node:assert/strict";
import { test } from "node:test";

import type { SelectionDocument } from "./capture.ts";
import { previewOf } from "./preview.ts";

const DOCUMENT: SelectionDocument = {
	normalizer: "figma-selection/1",
	elements: [
		{ id: "1:1", kind: "section", parent: null, name: "Journey" },
		{
			id: "1:2",
			kind: "table",
			parent: "1:1",
			rows: 1,
			columns: 2,
			headerRow: false,
			headerColumn: false,
		},
		{ id: "1:2/0/0", kind: "cell", parent: "1:2", row: 0, column: 0, text: "Goal" },
		{ id: "1:2/0/1", kind: "cell", parent: "1:2", row: 0, column: 1, text: "" },
		{
			id: "1:3",
			kind: "sticky",
			parent: "1:1",
			text: "Users compare prices across three shops before they decide\nsecond line",
		},
		{ id: "1:4", kind: "shape", parent: "1:1", text: "" },
		{ id: "1:5", kind: "connector", parent: "1:1", text: "leads to", from: "1:3", to: "1:4" },
		{ id: "1:6", kind: "connector", parent: null, text: "", from: null, to: "1:4" },
	],
	limitations: [
		{ code: "HIDDEN", count: 1 },
		{ code: "EXCLUDED", count: 2 },
		{ code: "NOT_CAPTURED", count: 3 },
	],
};

await test("previewOf: shows every element of the document, indented under its parent", () => {
	assert.deepStrictEqual(previewOf(DOCUMENT).rows, [
		{ depth: 0, text: "Section: Journey" },
		{ depth: 1, text: "Table, 1 row × 2 columns" },
		{ depth: 2, text: "Row 1, column 1: Goal" },
		{ depth: 2, text: "Row 1, column 2: (empty)" },
		{
			depth: 1,
			text: "Sticky note: Users compare prices across three shops before they decide\nsecond line",
		},
		{ depth: 1, text: "Shape: (empty)" },
		{
			depth: 1,
			text: "Connector “leads to” from “Users compare prices across three shops…” to a shape",
		},
		{ depth: 0, text: "Connector from nothing in the selection to a shape" },
	]);
});

await test("previewOf: says what was left out and why", () => {
	assert.deepStrictEqual(previewOf(DOCUMENT).notes, [
		"1 hidden layer is left out.",
		"2 items you left out.",
		"3 items are not captured: images, media, embeds, stamps, widgets and drawings.",
	]);
});

await test("previewOf: flags a document over 2 MiB or 5,000 elements", () => {
	assert.equal(previewOf(DOCUMENT).tooLarge, false);
	const large: SelectionDocument = {
		...DOCUMENT,
		elements: [{ id: "9:1", kind: "text", parent: null, text: "x".repeat(2 * 1024 * 1024) }],
	};
	assert.equal(previewOf(large).tooLarge, true);
	const many: SelectionDocument = {
		...DOCUMENT,
		elements: Array.from({ length: 5001 }, (_, index) => ({
			id: `9:${index}`,
			kind: "text" as const,
			parent: null,
			text: "x",
		})),
	};
	assert.equal(previewOf(many).tooLarge, true);
});
