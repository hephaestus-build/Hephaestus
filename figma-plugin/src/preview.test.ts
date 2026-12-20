import assert from "node:assert/strict";
import { test } from "node:test";

import type { SelectionDocument } from "./capture.ts";
import { previewOf, selectionLabel } from "./preview.ts";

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
		{ code: "HIDDEN", count: 1, nodeTypes: { GROUP: 1 } },
		{ code: "EXCLUDED", count: 2, nodeTypes: { STICKY: 2 } },
		{ code: "IMAGE", count: 3, nodeTypes: { RECTANGLE: 3 } },
		{ code: "MEDIA", count: 1, nodeTypes: { MEDIA: 1 } },
		{ code: "EMBED", count: 2, nodeTypes: { LINK_UNFURL: 2 } },
		{ code: "WIDGET", count: 1, nodeTypes: { WIDGET: 1 } },
		{ code: "DRAWING", count: 2, nodeTypes: { VECTOR: 2 } },
		{ code: "STAMP", count: 4, nodeTypes: { STAMP: 4 } },
		{ code: "NOT_PLACED", count: 2, nodeTypes: { STICKY: 2 } },
		{ code: "NOT_CAPTURED", count: 1, nodeTypes: { FUTURE_NOTE: 1 } },
	],
};

await test("the selection names its section, a table's whole grid and the included notes", () => {
	assert.equal(selectionLabel(DOCUMENT), "Journey · Table, 1 row × 2 columns · 1 note");
	assert.equal(
		selectionLabel({
			...DOCUMENT,
			elements: DOCUMENT.elements.filter((e) => e.kind !== "section"),
		}),
		"Table, 1 row × 2 columns · 1 note",
	);
	assert.equal(
		selectionLabel({ ...DOCUMENT, elements: DOCUMENT.elements.filter((e) => e.kind !== "sticky") }),
		"Journey · Table, 1 row × 2 columns",
	);
	const headed = DOCUMENT.elements.map((e) =>
		e.kind === "table" ? { ...e, rows: 3, columns: 3, headerRow: true, headerColumn: true } : e,
	);
	const second = headed.find((e) => e.kind === "table");
	assert.ok(second);
	assert.equal(
		selectionLabel({ ...DOCUMENT, elements: [...headed, { ...second, id: "1:9" }] }),
		"Journey · 2 tables · 1 note",
	);
	assert.equal(
		selectionLabel({ ...DOCUMENT, elements: headed }),
		"Journey · Table, 3 rows × 3 columns · 1 note",
		"headers count as rows and columns of the table",
	);
	assert.equal(selectionLabel({ ...DOCUMENT, elements: [] }), "No items included");
});

await test("previewOf: shows every element of the document, indented under its parent", () => {
	assert.deepStrictEqual(
		previewOf(DOCUMENT).rows.map(({ depth, text }) => ({ depth, text })),
		[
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
		],
	);
});

await test("previewOf: says what was left out and why", () => {
	assert.deepStrictEqual(previewOf(DOCUMENT).notes, [
		"1 hidden layer is left out.",
		"2 items you left out.",
		"3 images are left out.",
		"1 video or GIF is left out.",
		"2 embeds are left out.",
		"1 widget is left out.",
		"2 drawings are left out, so arrows drawn by hand do not count.",
		"4 stamps are left out.",
		"2 notes are on a table but in no one cell, so Hephaestus does not know their row and column.",
		"1 item is left out because Hephaestus cannot read it.",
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

await test("previewOf: keeps a left-out row in the list, unticked, and locks what is below it", () => {
	const offered = DOCUMENT;
	const document: SelectionDocument = {
		...DOCUMENT,
		elements: DOCUMENT.elements.filter(
			(element) => element.id !== "1:2" && element.parent !== "1:2",
		),
		limitations: [{ code: "EXCLUDED", count: 1, nodeTypes: { TABLE: 1 } }],
	};
	const { rows } = previewOf(document, offered);
	assert.deepStrictEqual(
		rows
			.slice(0, 3)
			.map(({ id, included, locked, headers }) => ({ id, included, locked, headers })),
		[
			{ id: "1:1", included: true, locked: false, headers: undefined },
			{ id: "1:2", included: false, locked: false, headers: { row: false, column: false } },
			{ id: "1:2/0/0", included: false, locked: true, headers: undefined },
		],
	);
	assert.deepStrictEqual(previewOf(document, offered).notes, ["1 item you left out."]);
});

const GRID: SelectionDocument = {
	normalizer: "figma-selection/1",
	elements: [
		{
			id: "2:1",
			kind: "table",
			parent: null,
			rows: 2,
			columns: 2,
			headerRow: true,
			headerColumn: true,
		},
		{ id: "2:1/0/0", kind: "cell", parent: "2:1", row: 0, column: 0, text: "Phase" },
		{ id: "2:1/0/1", kind: "cell", parent: "2:1", row: 0, column: 1, text: "Awareness\nphase 1" },
		{ id: "2:1/1/0", kind: "cell", parent: "2:1", row: 1, column: 0, text: "Goal" },
		{ id: "2:1/1/1", kind: "cell", parent: "2:1", row: 1, column: 1, text: "Find the shop" },
	],
	limitations: [],
};

await test("previewOf: names a cell by its confirmed headers, by their first line, and a header cell by its position", () => {
	assert.deepStrictEqual(
		previewOf(GRID).rows.map(({ text }) => text),
		[
			"Table, 2 rows × 2 columns",
			"Row 1, column 1: Phase",
			"Row 1, column 2: Awareness\nphase 1",
			"Row 2, column 1: Goal",
			"Goal × Awareness: Find the shop",
		],
	);
});

await test("previewOf: falls back to the position when a header cell is left out or empty", () => {
	const withoutHeader: SelectionDocument = {
		...GRID,
		elements: GRID.elements.filter((element) => element.id !== "2:1/1/0"),
	};
	assert.equal(
		previewOf(withoutHeader, GRID).rows.at(-1)?.text,
		"Row 2 × Awareness: Find the shop",
	);

	const rowOnly: SelectionDocument = {
		...GRID,
		elements: GRID.elements.map((element) =>
			element.kind === "table" ? { ...element, headerColumn: false } : element,
		),
	};
	assert.equal(previewOf(rowOnly).rows.at(-1)?.text, "Row 2 × Awareness: Find the shop");
});

await test("previewOf: falls back to the position when a header's first line is blank", () => {
	const blankFirstLine: SelectionDocument = {
		...GRID,
		elements: GRID.elements.map((element) =>
			element.id === "2:1/1/0" && element.kind === "cell"
				? { ...element, text: "  \nGoal" }
				: element,
		),
	};
	assert.equal(previewOf(blankFirstLine).rows.at(-1)?.text, "Row 2 × Awareness: Find the shop");
});

await test("previewOf: names the cell that a placed note sits in", () => {
	const placed: SelectionDocument = {
		...GRID,
		elements: [
			...GRID.elements,
			{ id: "2:2", kind: "sticky", parent: null, text: "Asks a friend", cell: "2:1/1/1" },
			{ id: "2:3", kind: "text", parent: null, text: "Phase notes", cell: "2:1/0/1" },
		],
	};
	assert.deepStrictEqual(
		previewOf(placed)
			.rows.slice(-2)
			.map(({ text }) => text),
		["Sticky note in Goal × Awareness: Asks a friend", "Text in Row 1, column 2: Phase notes"],
	);
});

await test("previewOf: shows every line of a connector label on one line", () => {
	const document: SelectionDocument = {
		normalizer: "figma-selection/1",
		elements: [
			{
				id: "6:1",
				kind: "connector",
				parent: null,
				text: "returns cup to\n\nrefund on arrival\n",
				from: null,
				to: null,
			},
		],
		limitations: [],
	};
	assert.equal(
		previewOf(document).rows[0]?.text,
		"Connector “returns cup to refund on arrival” from nothing in the selection to nothing in the selection",
	);
});

await test("previewOf: cuts a long connector end by characters, keeping an emoji whole, and groups a large count", () => {
	const document: SelectionDocument = {
		normalizer: "figma-selection/1",
		elements: [
			{ id: "7:1", kind: "shape", parent: null, text: `${"x".repeat(38)}\u{1F680}tail` },
			{ id: "7:2", kind: "connector", parent: null, text: "", from: "7:1", to: null },
			{
				id: "7:3",
				kind: "table",
				parent: null,
				rows: 1000,
				columns: 3,
				headerRow: false,
				headerColumn: false,
			},
		],
		limitations: [],
	};
	const rows = previewOf(document).rows.map(({ text }) => text);
	assert.equal(rows[1], `Connector from “${"x".repeat(38)}\u{1F680}…” to nothing in the selection`);
	assert.equal(rows[2], "Table, 1,000 rows × 3 columns");
});
