import assert from "node:assert/strict";
import { test } from "node:test";

import type { CaptureNode } from "./capture.ts";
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

await test("figjamPreview: a selected cell is read as its table, and the preview says so", () => {
	interface Node {
		readonly id: string;
		readonly type: string;
		readonly parent?: Node;
	}
	const whole: Node = { id: "5:1", type: "TABLE" };
	const cell: Node = { id: "5:1;0;0", type: "TABLE_CELL", parent: whole };
	const parentOf = (node: Node) => node.parent;
	assert.deepStrictEqual(figjamPreview(withWholeTables([cell], parentOf), DOCUMENTS), {
		kind: "DOCUMENT",
		root: "5:1",
		...DOCUMENTS,
		widened: true,
	});
	const direct = figjamPreview(withWholeTables([whole], parentOf), DOCUMENTS);
	assert.equal("widened" in direct, false, "a table selected as a whole was not widened");
	assert.equal(direct.root, "5:1");
});

await test("figjamPreview: no review node for more than one node or for a node that cannot hold the button", () => {
	const sticky = { id: "1:1", type: "STICKY" };
	const section = { id: "1:2", type: "SECTION" };
	assert.equal(figjamPreview({ nodes: [sticky], widened: false }, DOCUMENTS).root, undefined);
	assert.equal(
		figjamPreview({ nodes: [section, sticky], widened: false }, DOCUMENTS).root,
		undefined,
	);
	assert.equal(figjamPreview({ nodes: [section], widened: false }, DOCUMENTS).root, "1:2");
});
