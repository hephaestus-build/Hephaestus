import assert from "node:assert/strict";
import { test } from "node:test";

import type { CaptureNode, SelectionDocument } from "./capture.ts";
import type { PreviewRequest } from "./messages.ts";
import { createPreviewer, figjamPreview, type PreviewDocuments } from "./previewer.ts";
import { withWholeTables } from "./selection-summary.ts";

/** A table whose rows a collaborator can change between two previews. */
function table(grid: string[][]): CaptureNode {
	return {
		id: "1:2",
		type: "TABLE",
		get numRows() {
			return grid.length;
		},
		numColumns: 2,
		cellAt: (row, column) => ({ text: { characters: grid[row]?.[column] ?? "" } }),
	};
}

const PLAIN: PreviewRequest = { type: "preview", excluded: [], headers: [] };
const LEAVE_OUT_NOTE: PreviewRequest = { type: "preview", excluded: ["1:2/1/1"], headers: [] };

await test("previewer: applies the member's choices to the selection they were made on", () => {
	const grid = [
		["Phase", "Notes"],
		["Interview", "a note to leave out"],
	];
	const preview = createPreviewer();
	assert.equal(preview([table(grid)], PLAIN).changed, false);

	const result = preview([table(grid)], LEAVE_OUT_NOTE);
	assert.equal(result.changed, false);
	assert.doesNotMatch(JSON.stringify(result.document), /a note to leave out/u);
	assert.match(JSON.stringify(result.offered), /a note to leave out/u);
});

await test("previewer: applies no choice once a row is inserted, because a position now names another cell", () => {
	const grid = [
		["Phase", "Notes"],
		["Interview", "a note to leave out"],
	];
	const preview = createPreviewer();
	preview([table(grid)], PLAIN);
	preview([table(grid)], LEAVE_OUT_NOTE);

	grid.splice(1, 0, ["Survey", "a new note"]);
	const result = preview([table(grid)], LEAVE_OUT_NOTE);

	// Position 1/1 now holds "a new note". It is not left out in its place: no choice applies, and the panel says so.
	assert.equal(result.changed, true);
	assert.match(JSON.stringify(result.document), /a new note/u);
	assert.deepStrictEqual(result.document, result.offered);
});

await test("previewer: applies no choice that arrives before any preview of the selection", () => {
	const result = createPreviewer()([table([["only", "row"]])], LEAVE_OUT_NOTE);
	assert.equal(result.changed, true);
	assert.deepStrictEqual(result.document.limitations, []);
});

await test("previewer: keeps the choices while only the member's choices change", () => {
	const grid = [
		["Phase", "Notes"],
		["Interview", "a note to leave out"],
	];
	const preview = createPreviewer();
	preview([table(grid)], PLAIN);
	preview([table(grid)], LEAVE_OUT_NOTE);
	const result = preview([table(grid)], {
		...LEAVE_OUT_NOTE,
		headers: [{ table: "1:2", row: true, column: false }],
	});
	assert.equal(result.changed, false);
	assert.deepStrictEqual(result.document.limitations, [
		{ code: "EXCLUDED", count: 1, nodeTypes: { TABLE_CELL: 1 } },
	]);
});

await test("previewer: sends the headers that the panel shows, also when a header cell is left out", () => {
	const grid = [
		["", "Do"],
		["Pains", "slow"],
		["Gains", "fast"],
	];
	const preview = createPreviewer();
	preview([table(grid)], PLAIN);

	const result = preview([table(grid)], { type: "preview", excluded: ["1:2/0/1"], headers: [] });
	const sent = result.document.elements.find((element) => element.kind === "table");
	const shown = result.offered.elements.find((element) => element.kind === "table");
	assert.ok(sent?.kind === "table" && shown?.kind === "table");
	assert.equal(shown.headerRow, true);
	assert.equal(sent.headerRow, shown.headerRow);
	assert.equal(sent.headerColumn, shown.headerColumn);
});

const DOCUMENTS: PreviewDocuments = {
	document: { normalizer: "figma-selection/1", elements: [], limitations: [] },
	offered: { normalizer: "figma-selection/1", elements: [], limitations: [] },
	changed: false,
};
const EMPTY_PAGE = { children: [] };

await test("figjamPreview: a selected cell is read as its table, and the preview says so", () => {
	interface Node {
		readonly id: string;
		readonly type: string;
		readonly parent?: Node;
	}
	const whole: Node = { id: "5:1", type: "TABLE" };
	const cell: Node = { id: "5:1;0;0", type: "TABLE_CELL", parent: whole };
	const parentOf = (node: Node) => node.parent;
	assert.deepStrictEqual(
		figjamPreview(withWholeTables([cell], parentOf), DOCUMENTS, { children: [whole] }),
		{
			root: "5:1",
			...DOCUMENTS,
			extent: "WHOLE_PAGE",
			widened: true,
		},
	);
	const direct = figjamPreview(withWholeTables([whole], parentOf), DOCUMENTS, EMPTY_PAGE);
	assert.equal("widened" in direct, false, "a table selected as a whole was not widened");
	assert.equal(direct.root, "5:1");
});

await test("figjamPreview: no review node for more than one node or for a node that cannot hold the button", () => {
	const sticky = { id: "1:1", type: "STICKY" };
	const section = { id: "1:2", type: "SECTION" };
	assert.equal(
		figjamPreview({ nodes: [sticky], widened: false }, DOCUMENTS, EMPTY_PAGE).root,
		undefined,
	);
	assert.equal(
		figjamPreview({ nodes: [section, sticky], widened: false }, DOCUMENTS, EMPTY_PAGE).root,
		undefined,
	);
	assert.equal(
		figjamPreview({ nodes: [section], widened: false }, DOCUMENTS, EMPTY_PAGE).root,
		"1:2",
	);
});

const SECTION = { id: "1:1", type: "SECTION" };
const NOTE = { id: "1:2", type: "STICKY" };
const IMAGE = { id: "1:3", type: "RECTANGLE" };

/** The extent of a selection on a page, when the document left these out. */
function extentOf(
	nodes: readonly { id: string; type: string }[],
	children: readonly { id: string; visible?: boolean }[],
	...left: SelectionDocument["limitations"][number]["code"][]
) {
	const document = {
		...DOCUMENTS.document,
		limitations: left.map((code) => ({ code, count: 1, nodeTypes: {} })),
	};
	return figjamPreview({ nodes, widened: false }, { ...DOCUMENTS, document }, { children }).extent;
}

await test("figjamPreview: the whole page is each visible item on it, in any order", () => {
	assert.equal(extentOf([NOTE, SECTION], [SECTION, NOTE]), "WHOLE_PAGE");
	assert.equal(extentOf([SECTION], [SECTION, NOTE]), "PART_OF_PAGE");
	assert.equal(extentOf([], []), "PART_OF_PAGE", "no selection holds a page");
	assert.equal(
		extentOf([{ id: "1:9", type: "STICKY" }], [SECTION]),
		"PART_OF_PAGE",
		"a note in it",
	);
});

await test("figjamPreview: a hidden item on the page changes nothing", () => {
	assert.equal(extentOf([SECTION], [SECTION, { ...NOTE, visible: false }]), "WHOLE_PAGE");
	assert.equal(extentOf([SECTION], [SECTION], "HIDDEN"), "WHOLE_PAGE");
	assert.equal(extentOf([SECTION], [SECTION, { ...NOTE, visible: true }]), "PART_OF_PAGE");
});

await test("figjamPreview: an item that the capture leaves out must be selected, so that the document counts it", () => {
	assert.equal(extentOf([SECTION, IMAGE], [SECTION, IMAGE], "IMAGE"), "WHOLE_PAGE");
	assert.equal(extentOf([SECTION], [SECTION, IMAGE]), "PART_OF_PAGE");
});

await test("figjamPreview: readable content that the member or a failed read left out makes it a part", () => {
	assert.equal(extentOf([SECTION], [SECTION], "EXCLUDED"), "PART_OF_PAGE");
	assert.equal(extentOf([SECTION], [SECTION], "NOT_CAPTURED"), "PART_OF_PAGE");
});

await test("figjamPreview: a page that Figma refuses to read is a part", () => {
	const deleted = {
		id: "1:4",
		get visible(): boolean {
			throw new Error("The node with id 1:4 does not exist");
		},
	};
	assert.equal(extentOf([SECTION], [SECTION, deleted]), "PART_OF_PAGE");
});
