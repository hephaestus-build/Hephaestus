import assert from "node:assert/strict";
import { test } from "node:test";

import { captureSelection, type CaptureNode } from "./capture.ts";
import { ELEMENT_LIMIT, summarizeSelection, withWholeTables } from "./selection-summary.ts";

/** A table's `cellAt`, which the summary needs only to be present. */
const cellAt = () => ({ text: { characters: "" } });

await test("summarizeSelection: says when nothing is selected", () => {
	assert.deepStrictEqual(summarizeSelection([]), { kind: "EMPTY" });
});

await test("summarizeSelection: counts readable elements, leaves out hidden ones with everything below them, and counts the rest as not captured", () => {
	const section = {
		type: "SECTION",
		children: [
			{ type: "STICKY" },
			{ type: "STICKY", visible: false, children: [{ type: "TEXT" }] },
			{ type: "MEDIA" },
			{ type: "TABLE", numRows: 1, numColumns: 2, cellAt },
		],
	};
	assert.deepStrictEqual(summarizeSelection([section]), {
		kind: "READY",
		selected: 1,
		elements: 5,
		notCaptured: 1,
		hidden: 1,
	});
});

/** A text node whose text is its ID. */
function text(id: string): CaptureNode {
	return { id, type: "TEXT", characters: id };
}

await test("summarizeSelection: counts the items that the capture sends, not the groups, frames, shapes and instances it does not", () => {
	const section: CaptureNode = {
		id: "1:1",
		type: "SECTION",
		name: "Journey",
		children: [
			{ id: "2:1", type: "GROUP", children: [text("3:1"), text("3:2")] },
			{ id: "2:2", type: "FRAME", children: [text("3:3")] },
			{ id: "2:3", type: "RECTANGLE" },
			{ id: "2:4", type: "INSTANCE", children: [text("3:4")] },
			{ id: "2:5", type: "STICKY", text: { characters: "Note" } },
		],
	};
	const sent = captureSelection([section]).elements.length;
	assert.equal(sent, 5);
	assert.deepStrictEqual(summarizeSelection([section]), {
		kind: "READY",
		selected: 1,
		elements: sent,
		notCaptured: 2,
		hidden: 0,
	});
});

await test("summarizeSelection: says when the selection holds nothing the capture reads", () => {
	assert.deepStrictEqual(summarizeSelection([{ type: "MEDIA" }, { type: "EMBED" }]), {
		kind: "UNSUPPORTED",
		notCaptured: 2,
	});
});

await test("summarizeSelection: refuses a selection over the element limit", () => {
	const children = Array.from({ length: ELEMENT_LIMIT }, () => ({ type: "STICKY" }));
	assert.deepStrictEqual(summarizeSelection([{ type: "SECTION", children }]), {
		kind: "TOO_LARGE",
		elements: ELEMENT_LIMIT + 1,
	});
});

/** A table as Figma gives it: no `children`, only its rows and columns (review of #5477). */
await test("summarizeSelection: counts a table and each of its cells", () => {
	assert.deepStrictEqual(
		summarizeSelection([{ type: "TABLE", numRows: 7, numColumns: 5, cellAt }]),
		{
			kind: "READY",
			selected: 1,
			elements: 1 + 7 * 5,
			notCaptured: 0,
			hidden: 0,
		},
	);
});

await test("summarizeSelection: a table without cellAt counts once as not captured, as the capture leaves it out", () => {
	const table: CaptureNode = { id: "4:1", type: "TABLE", numRows: 2, numColumns: 3 };
	const sent = captureSelection([table]);
	assert.deepStrictEqual(sent.elements, []);
	assert.deepStrictEqual(sent.limitations, [
		{ code: "NOT_CAPTURED", count: 1, nodeTypes: { TABLE: 1 } },
	]);
	assert.deepStrictEqual(summarizeSelection([table]), { kind: "UNSUPPORTED", notCaptured: 1 });
});

await test("summarizeSelection: a table over the element limit is too large", () => {
	assert.equal(
		summarizeSelection([{ type: "TABLE", numRows: ELEMENT_LIMIT / 50, numColumns: 50, cellAt }])
			.kind,
		"TOO_LARGE",
	);
});

await test("summarizeSelection: vector art and freehand drawing yield no element", () => {
	assert.deepStrictEqual(summarizeSelection([{ type: "VECTOR" }, { type: "HIGHLIGHT" }]), {
		kind: "UNSUPPORTED",
		notCaptured: 2,
	});
});

await test("summarizeSelection: an all-hidden selection says so", () => {
	assert.deepStrictEqual(summarizeSelection([{ type: "STICKY", visible: false }]), {
		kind: "ALL_HIDDEN",
		hidden: 1,
	});
});

await test("summarizeSelection: counts the children of a section whose contents are hidden as hidden", () => {
	const section = {
		type: "SECTION",
		sectionContentsHidden: true,
		children: [{ type: "STICKY" }, { type: "TABLE", numRows: 2, numColumns: 2, cellAt }],
	};
	assert.deepStrictEqual(summarizeSelection([section]), {
		kind: "READY",
		selected: 1,
		elements: 1,
		notCaptured: 0,
		hidden: 2,
	});
});

interface Node {
	readonly id: string;
	readonly type: string;
	readonly parent?: Node;
}
const parentOf = (node: Node) => node.parent;

await test("withWholeTables: a selected cell stands for its whole table, read once and in the cell's place", () => {
	const table: Node = { id: "5:1", type: "TABLE" };
	const note: Node = { id: "5:2", type: "STICKY" };
	const cell = (id: string): Node => ({ id, type: "TABLE_CELL", parent: table });
	assert.deepStrictEqual(withWholeTables([cell("5:1;0;0")], parentOf), {
		nodes: [table],
		widened: true,
	});
	assert.deepStrictEqual(
		withWholeTables([note, cell("5:1;0;0"), cell("5:1;1;2"), table], parentOf),
		{ nodes: [note, table], widened: true },
	);
	assert.deepStrictEqual(withWholeTables([note, table], parentOf), {
		nodes: [note, table],
		widened: false,
	});
	const orphan: Node = { id: "6:1", type: "TABLE_CELL" };
	assert.deepStrictEqual(
		withWholeTables([orphan], parentOf),
		{ nodes: [orphan], widened: false },
		"a cell without its table stays as it is",
	);
});

await test("withWholeTables: a cell's table inside a selected section is read with the section, not twice", () => {
	const section: Node = { id: "7:1", type: "SECTION" };
	const frame: Node = { id: "7:2", type: "FRAME", parent: section };
	const table: Node = { id: "7:3", type: "TABLE", parent: frame };
	const cell: Node = { id: "7:3;0;0", type: "TABLE_CELL", parent: table };
	assert.deepStrictEqual(withWholeTables([section, cell], parentOf), {
		nodes: [section],
		widened: true,
	});
	assert.deepStrictEqual(withWholeTables([cell, frame], parentOf), {
		nodes: [frame],
		widened: true,
	});
});
