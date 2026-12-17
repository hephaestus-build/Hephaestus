import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import path from "node:path";
import { test } from "node:test";

import { captureSelection, type CaptureNode } from "./capture.ts";

// The server's figma-selection/1 indexer reads this file in its own tests (FigmaSelectionIndexerTest and
// SnapshotIndexerContractTest), so the document the plugin writes is the document the server reads.
const FIXTURE = path.join(
	import.meta.dirname,
	"../../server/application/src/test/resources/team-review/figma-v1.json",
);

const CELLS = [
	["Phase", "Use", "Return"],
	["Gains", "Refunds arrive the same day", "Fewer cups in park bins"],
	["Wider impact", "", "Less waste at events"],
];

/** A synthetic refill journey board, as FigJam's plugin API presents it. */
const BOARD: CaptureNode = {
	id: "10:1",
	type: "SECTION",
	name: "Refill journey",
	children: [
		{
			id: "10:2",
			type: "TABLE",
			numRows: 3,
			numColumns: 3,
			cellAt: (row, column) => ({ text: { characters: CELLS[row]?.[column] ?? "" } }),
		},
		{
			id: "10:3",
			type: "STICKY",
			text: { characters: "Kiosk staff refill cups\r\nwithout a queue" },
		},
		{ id: "10:4", type: "SHAPE_WITH_TEXT", text: { characters: "Deposit machine" } },
		{
			id: "10:5",
			type: "CONNECTOR",
			text: { characters: "returns cup to" },
			connectorStart: { endpointNodeId: "10:3" },
			connectorEnd: { endpointNodeId: "10:4" },
		},
		{
			id: "10:6",
			type: "CONNECTOR",
			text: { characters: "" },
			connectorStart: { endpointNodeId: "10:4" },
			connectorEnd: { position: { x: 900, y: 40 } },
		},
		{ id: "10:7", type: "STICKY", visible: false, text: { characters: "draft" } },
		// An empty text: the preview and the server's index both read it as "(empty)".
		{ id: "10:9", type: "TEXT", characters: "" },
		{ id: "10:8", type: "CODE_BLOCK" },
	],
};

await test("captureSelection: writes exactly the document that the server's indexer fixture holds", async () => {
	const expected: unknown = JSON.parse(await readFile(FIXTURE, "utf8"));
	const document = captureSelection([BOARD], {
		headers: new Map([["10:2", { row: true, column: true }]]),
	});
	assert.deepStrictEqual(document, expected);
});
