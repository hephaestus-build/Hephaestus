import assert from "node:assert/strict";
import { test } from "node:test";

import { captureSelection, cellId, type CaptureNode } from "./capture.ts";

const TABLE_TEXT = [
	["", "Awareness", "Purchase"],
	["Goal", "Find the shop", ""],
];

/** A synthetic journey board: a section with a two-by-three table, two notes and a connector between them. */
function journey(): CaptureNode {
	// The board does not show the author and supplies no RGB value.
	const sticky = {
		id: "1:3",
		type: "STICKY",
		text: { characters: "Users\r\ncompare prices" },
		authorName: "Ada",
		fills: [{ type: "SOLID" }],
		getPluginData: () => "private",
	};
	return {
		id: "1:1",
		type: "SECTION",
		name: "Journey",
		children: [
			{
				id: "1:2",
				type: "TABLE",
				numRows: 2,
				numColumns: 3,
				cellAt: (row, column) => ({ text: { characters: TABLE_TEXT[row]?.[column] ?? "" } }),
			},
			sticky,
			{ id: "1:4", type: "SHAPE_WITH_TEXT", text: { characters: "Checkout" } },
			{
				id: "1:5",
				type: "CONNECTOR",
				text: { characters: "leads to" },
				connectorStart: { endpointNodeId: "1:3" },
				connectorEnd: { endpointNodeId: "1:4" },
			},
			{
				id: "1:6",
				type: "CONNECTOR",
				text: { characters: "" },
				connectorStart: { endpointNodeId: "1:4" },
				connectorEnd: { endpointNodeId: "9:9" },
			},
			{ id: "1:7", type: "STICKY", visible: false, text: { characters: "hidden draft" } },
			{ id: "1:8", type: "MEDIA" },
		],
	};
}

await test("captureSelection: writes the section, the table with every cell, the notes and the connectors in order", () => {
	assert.deepStrictEqual(captureSelection([journey()]), {
		normalizer: "figma-selection/1",
		elements: [
			{ id: "1:1", kind: "section", parent: null, name: "Journey" },
			{
				id: "1:2",
				kind: "table",
				parent: "1:1",
				rows: 2,
				columns: 3,
				headerRow: true,
				headerColumn: true,
			},
			{ id: "1:2/0/0", kind: "cell", parent: "1:2", row: 0, column: 0, text: "" },
			{ id: "1:2/0/1", kind: "cell", parent: "1:2", row: 0, column: 1, text: "Awareness" },
			{ id: "1:2/0/2", kind: "cell", parent: "1:2", row: 0, column: 2, text: "Purchase" },
			{ id: "1:2/1/0", kind: "cell", parent: "1:2", row: 1, column: 0, text: "Goal" },
			{ id: "1:2/1/1", kind: "cell", parent: "1:2", row: 1, column: 1, text: "Find the shop" },
			{ id: "1:2/1/2", kind: "cell", parent: "1:2", row: 1, column: 2, text: "" },
			{ id: "1:3", kind: "sticky", parent: "1:1", text: "Users\ncompare prices" },
			{ id: "1:4", kind: "shape", parent: "1:1", text: "Checkout" },
			{ id: "1:5", kind: "connector", parent: "1:1", text: "leads to", from: "1:3", to: "1:4" },
			{ id: "1:6", kind: "connector", parent: "1:1", text: "", from: "1:4", to: null },
		],
		limitations: [
			{ code: "HIDDEN", count: 1, nodeTypes: { STICKY: 1 } },
			{ code: "MEDIA", count: 1, nodeTypes: { MEDIA: 1 } },
		],
	});
});

await test("captureSelection: tells a connector end attached to nothing from one attached outside the document", () => {
	const document = captureSelection([
		{ id: "3:1", type: "STICKY", text: { characters: "Start" } },
		{
			id: "3:2",
			type: "CONNECTOR",
			text: { characters: "" },
			connectorStart: { endpointNodeId: "3:1" },
			connectorEnd: { position: { x: 10, y: 20 } },
		},
		{
			id: "3:3",
			type: "CONNECTOR",
			text: { characters: "" },
			connectorStart: { position: { x: 0, y: 0 } },
			connectorEnd: { endpointNodeId: "9:9" },
		},
		{
			id: "3:4",
			type: "CONNECTOR",
			text: { characters: "" },
			connectorStart: { endpointNodeId: "9:8" },
			connectorEnd: { endpointNodeId: "3:1" },
		},
	]);
	assert.deepStrictEqual(document.elements.slice(1), [
		{
			id: "3:2",
			kind: "connector",
			parent: null,
			text: "",
			from: "3:1",
			to: null,
			freeEnds: ["to"],
		},
		{
			id: "3:3",
			kind: "connector",
			parent: null,
			text: "",
			from: null,
			to: null,
			freeEnds: ["from"],
		},
		{ id: "3:4", kind: "connector", parent: null, text: "", from: null, to: "3:1" },
	]);
});

await test("captureSelection: marks headers only where the member confirmed them", () => {
	const document = captureSelection([journey()], {
		headers: new Map([["1:2", { row: true, column: false }]]),
	});
	assert.deepStrictEqual(document.elements[1], {
		id: "1:2",
		kind: "table",
		parent: "1:1",
		rows: 2,
		columns: 3,
		headerRow: true,
		headerColumn: false,
	});
});

await test("captureSelection: leaves out what the member excluded, everything below it, and any connector end it held", () => {
	const document = captureSelection([journey()], {
		excluded: new Set(["1:3", cellId("1:2", 1, 1)]),
	});
	const ids = new Set(document.elements.map((element) => element.id));
	assert.ok(!ids.has("1:3"));
	assert.ok(!ids.has("1:2/1/1"));
	assert.deepStrictEqual(
		document.elements.find((element) => element.id === "1:5"),
		{ id: "1:5", kind: "connector", parent: "1:1", text: "leads to", from: null, to: "1:4" },
	);
	assert.deepStrictEqual(document.limitations, [
		{ code: "HIDDEN", count: 1, nodeTypes: { STICKY: 1 } },
		{ code: "EXCLUDED", count: 2, nodeTypes: { TABLE_CELL: 1, STICKY: 1 } },
		{ code: "MEDIA", count: 1, nodeTypes: { MEDIA: 1 } },
	]);

	const withoutSection = captureSelection([journey()], { excluded: new Set(["1:1"]) });
	assert.deepStrictEqual(withoutSection, {
		normalizer: "figma-selection/1",
		elements: [],
		limitations: [{ code: "EXCLUDED", count: 1, nodeTypes: { SECTION: 1 } }],
	});
});

await test("captureSelection: a group adds no element, and its children keep the group's parent", () => {
	const document = captureSelection([
		{ id: "2:1", type: "GROUP", children: [{ id: "2:2", type: "TEXT", characters: "Persona" }] },
	]);
	assert.deepStrictEqual(document.elements, [
		{ id: "2:2", kind: "text", parent: null, text: "Persona" },
	]);
});

await test("captureSelection: reads nothing below a node it does not capture", () => {
	const document = captureSelection([
		{
			id: "3:1",
			type: "WIDGET",
			children: [{ id: "3:2", type: "STICKY", text: { characters: "inside a widget" } }],
		},
	]);
	assert.deepStrictEqual(document, {
		normalizer: "figma-selection/1",
		elements: [],
		limitations: [{ code: "WIDGET", count: 1, nodeTypes: { WIDGET: 1 } }],
	});
});

await test("captureSelection: counts each node it does not read by its kind", () => {
	const document = captureSelection([
		{ id: "6:1", type: "RECTANGLE", fills: [{ type: "IMAGE" }] },
		{ id: "6:2", type: "RECTANGLE", fills: [{ type: "SOLID" }] },
		{ id: "6:3", type: "MEDIA" },
		{ id: "6:4", type: "EMBED" },
		{ id: "6:5", type: "LINK_UNFURL" },
		{ id: "6:6", type: "WIDGET" },
		{ id: "6:7", type: "HIGHLIGHT" },
		{ id: "6:8", type: "VECTOR" },
		{ id: "6:9", type: "STAMP" },
		{ id: "6:10", type: "CODE_BLOCK" },
		{ id: "6:11", type: "SLICE", fills: Symbol("mixed") },
	]);
	assert.deepStrictEqual(document, {
		normalizer: "figma-selection/1",
		elements: [],
		limitations: [
			{ code: "IMAGE", count: 1, nodeTypes: { RECTANGLE: 1 } },
			{ code: "MEDIA", count: 1, nodeTypes: { MEDIA: 1 } },
			{ code: "EMBED", count: 2, nodeTypes: { EMBED: 1, LINK_UNFURL: 1 } },
			{ code: "WIDGET", count: 1, nodeTypes: { WIDGET: 1 } },
			{ code: "DRAWING", count: 3, nodeTypes: { RECTANGLE: 1, HIGHLIGHT: 1, VECTOR: 1 } },
			{ code: "STAMP", count: 1, nodeTypes: { STAMP: 1 } },
			{ code: "NOT_CAPTURED", count: 2, nodeTypes: { CODE_BLOCK: 1, SLICE: 1 } },
		],
	});
});

await test("unknown nodes still limit the review and contribute only their types and counts", () => {
	const unknown = { type: "FUTURE_NOTE", name: "private", characters: "private" };
	const document = captureSelection([
		{ ...unknown, id: "2:1" },
		{ ...unknown, id: "2:2" },
		{ id: "2:3", type: "FUTURE_ARROW" },
		{ id: "2:4", type: "not a type token" },
	]);
	assert.deepStrictEqual(document.elements, []);
	assert.deepStrictEqual(document.limitations, [
		{ code: "NOT_CAPTURED", count: 4, nodeTypes: { FUTURE_NOTE: 2, FUTURE_ARROW: 1, UNKNOWN: 1 } },
	]);
});

function headerTable(rows: string[][], id = "11:1"): CaptureNode {
	return {
		id,
		type: "TABLE",
		numRows: rows.length,
		numColumns: rows[0]?.length ?? 0,
		cellAt: (row, column) => ({ text: { characters: rows[row]?.[column] ?? "" } }),
	};
}

function headerFlags(document: ReturnType<typeof captureSelection>): boolean[][] {
	return document.elements.flatMap((element) =>
		element.kind === "table" ? [[element.headerRow, element.headerColumn]] : [],
	);
}

await test("captureSelection: ticks a first row and column of short labels as headers until the member chooses", () => {
	const labelled = [
		["", "Explore", "Use"],
		["User actions", "", ""],
		["Pains", "", ""],
	];
	assert.deepStrictEqual(headerFlags(captureSelection([headerTable(labelled)])), [[true, true]]);
	assert.deepStrictEqual(
		headerFlags(
			captureSelection([headerTable(labelled)], {
				headers: new Map([["11:1", { row: false, column: true }]]),
			}),
		),
		[[false, true]],
		"the member's choice wins",
	);
	const blank = [
		["", "Explore", ""],
		["User actions", "a", "b"],
	];
	const twoLines = [
		["", "Explore\nphase 1", "Use"],
		["Two\nlines", "a", "b"],
	];
	const long = [
		["", "x".repeat(61), "Use"],
		["Pains", "a", "b"],
	];
	assert.deepStrictEqual(
		headerFlags(
			captureSelection([
				headerTable(blank),
				headerTable(twoLines, "11:2"),
				headerTable(long, "11:3"),
			]),
		),
		[
			[false, true],
			[false, false],
			[false, true],
		],
	);
	const covered: CaptureNode = {
		...headerTable(labelled),
		absoluteBoundingBox: { x: 0, y: 0, width: 300, height: 150 },
		cellAt: (row, column) => ({
			text: { characters: labelled[row]?.[column] ?? "" },
			width: 100,
			height: 50,
		}),
	};
	const onHeader = {
		id: "11:9",
		type: "STICKY",
		text: { characters: "note" },
		absoluteBoundingBox: { x: 140, y: 15, width: 20, height: 20 },
	};
	assert.deepStrictEqual(
		headerFlags(captureSelection([covered, onHeader])),
		[[false, true]],
		"a note on a header cell",
	);
});

await test("captureSelection: reads a frame's contents as a group's", () => {
	const document = captureSelection([
		{
			id: "7:1",
			type: "SECTION",
			name: "Map",
			children: [
				{
					id: "7:2",
					type: "FRAME",
					children: [{ id: "7:3", type: "STICKY", text: { characters: "Books a room" } }],
				},
			],
		},
	]);
	assert.deepStrictEqual(document.elements, [
		{ id: "7:1", kind: "section", parent: null, name: "Map" },
		{ id: "7:3", kind: "sticky", parent: "7:1", text: "Books a room" },
	]);
	assert.deepStrictEqual(document.limitations, []);
});

/** A 2 × 3 table at (0, 0): columns 100 wide, rows 50 high. */
function grid(id: string, x = 0, y = 0): CaptureNode {
	return {
		id,
		type: "TABLE",
		numRows: 2,
		numColumns: 3,
		absoluteBoundingBox: { x, y, width: 300, height: 100 },
		cellAt: () => ({ text: { characters: "" }, width: 100, height: 50 }),
	};
}

/** A 20 × 20 note centred on (x, y). */
function noteAt(id: string, x: number, y: number): CaptureNode {
	return {
		id,
		type: "STICKY",
		text: { characters: id },
		absoluteBoundingBox: { x: x - 10, y: y - 10, width: 20, height: 20 },
	};
}

function placed(document: ReturnType<typeof captureSelection>): Record<string, string | undefined> {
	return Object.fromEntries(
		document.elements.flatMap((element) =>
			element.kind === "sticky" ? [[element.id, element.cell]] : [],
		),
	);
}

await test("captureSelection: places a note in the one table cell under its centre", () => {
	const document = captureSelection([
		grid("8:1"),
		noteAt("in", 250, 75),
		noteAt("edge", 100, 25),
		noteAt("near-edge", 101.5, 25),
		noteAt("off", 350, 25),
		{ id: "unplaced", type: "STICKY", text: { characters: "no box" } },
	]);
	assert.deepStrictEqual(placed(document), {
		in: "8:1/1/2",
		edge: undefined,
		"near-edge": undefined,
		off: undefined,
		unplaced: undefined,
	});
	assert.equal(
		document.elements.some((element) => "cell" in element && element.id !== "in"),
		false,
		"an unplaced note writes no cell key",
	);
});

await test("captureSelection: a note's text places nothing, even when it reads like a cell, a header or a label line", () => {
	// Only geometry places a note and only cell text marks headers. A script or a review reads note text as content.
	const labelled = [
		["", "Explore", "Use"],
		["User actions", "", ""],
		["Pains", "", ""],
	];
	const table: CaptureNode = {
		...headerTable(labelled),
		absoluteBoundingBox: { x: 0, y: 0, width: 300, height: 150 },
		cellAt: (row, column) => ({
			text: { characters: labelled[row]?.[column] ?? "" },
			width: 100,
			height: 50,
		}),
	};
	const notes = [
		{ id: "body", x: 150, y: 75, imitation: "Row 2 × column 0: Pains" },
		{ id: "header-like", x: 250, y: 125, imitation: "Explore" },
		{
			id: "label-line",
			x: 450,
			y: 25,
			imitation: "Sticky note in Explore × User actions: compares prices",
		},
		{ id: "cell-id", x: 450, y: 125, imitation: "11:1/1/1" },
		{ id: "edge", x: 200, y: 75, imitation: "Use × Pains: on the line" },
	];
	const capture = (text: (id: string, imitation: string) => string) =>
		captureSelection([
			table,
			...notes.map(({ id, x, y, imitation }) => ({
				...noteAt(id, x, y),
				text: { characters: text(id, imitation) },
			})),
		]);
	const plain = capture((id) => `note ${id}`);
	const imitating = capture((_, imitation) => imitation);

	assert.deepStrictEqual(placed(plain), {
		body: "11:1/1/1",
		"header-like": "11:1/2/2",
		"label-line": undefined,
		"cell-id": undefined,
		edge: undefined,
	});
	assert.deepStrictEqual(placed(imitating), placed(plain));
	assert.deepStrictEqual(headerFlags(imitating), headerFlags(plain));
	assert.deepStrictEqual(headerFlags(plain), [[true, true]]);
	assert.deepStrictEqual(
		imitating.elements.flatMap((element) => (element.kind === "sticky" ? [element.text] : [])),
		notes.map(({ imitation }) => imitation),
		"the text stays as the member wrote it",
	);
});

await test("captureSelection: counts a note over a table in no one cell as NOT_PLACED and names the table", () => {
	const unsized: CaptureNode = {
		...grid("8:2", 1000),
		cellAt: () => ({ text: { characters: "" } }),
	};
	const document = captureSelection([
		grid("8:1"),
		unsized,
		noteAt("in", 250, 75),
		noteAt("edge", 100, 25),
		// The centre is off the table, and the note still covers part of it.
		noteAt("overhang", 305, 25),
		noteAt("unsized", 1050, 25),
		// Touching the table's edge is not lying over it.
		noteAt("touching", 310, 25),
		noteAt("off", 350, 25),
		{
			id: "shape",
			type: "SHAPE_WITH_TEXT",
			text: { characters: "on an edge" },
			absoluteBoundingBox: { x: 90, y: 40, width: 20, height: 20 },
		},
	]);
	const overTables = Object.fromEntries(
		document.elements.flatMap((element) =>
			"tables" in element && element.tables !== undefined ? [[element.id, element.tables]] : [],
		),
	);
	assert.deepStrictEqual(overTables, {
		edge: ["8:1"],
		overhang: ["8:1"],
		unsized: ["8:2"],
		shape: ["8:1"],
	});
	assert.deepStrictEqual(document.limitations, [
		{ code: "NOT_PLACED", count: 4, nodeTypes: { STICKY: 3, SHAPE_WITH_TEXT: 1 } },
	]);
	assert.equal(placed(document).in, "8:1/1/2", "a placed note names its cell and no table");
	assert.ok(!document.elements.some((element) => element.id === "in" && "tables" in element));
});

await test("captureSelection: calls cellAt on its table, as Figma requires, in a table inside a frame in a section", () => {
	const table: CaptureNode = {
		...grid("8:5"),
		// Figma's own method: called without its node as `this`, it throws.
		cellAt(row, column) {
			if (this !== table) {
				throw new Error("in cellAt: Expected node, got undefined");
			}
			return { text: { characters: `${row}${column}` }, width: 100, height: 50 };
		},
	};
	const document = captureSelection([
		{
			id: "8:3",
			type: "SECTION",
			name: "Journey",
			children: [{ id: "8:4", type: "FRAME", children: [table, noteAt("in", 250, 75)] }],
		},
	]);
	assert.deepStrictEqual(placed(document), { in: "8:5/1/2" });
	assert.equal(document.elements.filter((element) => element.kind === "cell").length, 6);
});

await test("captureSelection: leaves out and counts a node that Figma cannot give, and reads the rest", () => {
	const throwing: CaptureNode = {
		...grid("8:6"),
		cellAt: () => {
			throw new Error("in cellAt: Expected node, got undefined");
		},
	};
	const unreadable: CaptureNode = {
		id: "8:8",
		type: "STICKY",
		get text(): { characters: string } {
			throw new Error("The node with id 8:8 does not exist");
		},
	};
	const document = captureSelection([
		{
			id: "8:3",
			type: "SECTION",
			name: "Journey",
			children: [
				{ id: "8:4", type: "FRAME", children: [throwing, unreadable] },
				noteAt("kept", 250, 75),
			],
		},
	]);
	assert.deepStrictEqual(
		document.elements.map((element) => element.id),
		["8:3", "kept"],
	);
	assert.deepStrictEqual(document.limitations, [
		{ code: "NOT_CAPTURED", count: 2, nodeTypes: { TABLE: 1, STICKY: 1 } },
	]);
});

await test("captureSelection: counts a table that Figma cannot give once, not also the cells left out of it", () => {
	const table: CaptureNode = {
		...grid("8:9"),
		cellAt: () => {
			throw new Error("in cellAt: Expected node, got undefined");
		},
	};
	const document = captureSelection([table], { excluded: new Set([cellId("8:9", 0, 0)]) });
	assert.deepStrictEqual(document.elements, []);
	assert.deepStrictEqual(document.limitations, [
		{ code: "NOT_CAPTURED", count: 1, nodeTypes: { TABLE: 1 } },
	]);
});

await test("captureSelection: places no note over two tables, a left-out cell, a table without sizes or a turned or mirrored table", () => {
	const unsized: CaptureNode = {
		...grid("9:3", 1000),
		cellAt: () => ({ text: { characters: "" } }),
	};
	const document = captureSelection(
		[
			grid("9:1"),
			grid("9:2", 200),
			unsized,
			// Turned 90° about its corner: the bounding box is unchanged, the cells are not where it says.
			{
				...grid("9:4", 2000),
				absoluteTransform: [
					[0, -1, 2000],
					[1, 0, 0],
				],
			},
			// A half turn and a mirror keep the axes but not their direction.
			{
				...grid("9:6", 4000),
				absoluteTransform: [
					[-1, 0, 4300],
					[0, -1, 100],
				],
			},
			{
				...grid("9:7", 5000),
				absoluteTransform: [
					[-1, 0, 5300],
					[0, 1, 0],
				],
			},
			// A full turn leaves float noise and still places notes.
			{
				...grid("9:5", 3000),
				absoluteTransform: [
					[1, -2.4e-16, 3000],
					[2.4e-16, 1, 0],
				],
			},
			noteAt("both", 250, 25),
			noteAt("left-out", 150, 25),
			noteAt("unsized", 1050, 25),
			noteAt("rotated", 2050, 25),
			noteAt("half-turn", 4150, 25),
			noteAt("mirrored", 5150, 25),
			noteAt("full-turn", 3150, 25),
		],
		{ excluded: new Set(["9:1/0/1"]) },
	);
	assert.deepStrictEqual(placed(document), {
		both: undefined,
		"left-out": undefined,
		unsized: undefined,
		rotated: undefined,
		"half-turn": undefined,
		mirrored: undefined,
		"full-turn": "9:5/0/1",
	});
	assert.deepStrictEqual(
		document.elements.flatMap((element) =>
			"tables" in element && element.tables !== undefined ? [[element.id, element.tables]] : [],
		),
		[
			["both", ["9:1", "9:2"]],
			["left-out", ["9:1"]],
			["unsized", ["9:3"]],
			["rotated", ["9:4"]],
			["half-turn", ["9:6"]],
			["mirrored", ["9:7"]],
		],
		"each unplaced note names every table it lies over",
	);
});

await test("captureSelection: counts only direct child types inside a hidden section", () => {
	// FigJam's "Hide section" sets this flag on the section. The children keep their own `visible`.
	const section = {
		id: "4:1",
		type: "SECTION",
		name: "Facilitator notes",
		sectionContentsHidden: true,
		children: [
			{
				id: "4:2",
				type: "STICKY",
				visible: true,
				get text(): never {
					throw new Error("Read hidden text");
				},
			},
		],
	};
	const document = captureSelection([section]);
	assert.deepStrictEqual(
		document.elements.map((element) => element.id),
		["4:1"],
	);
	assert.deepStrictEqual(document.limitations, [
		{ code: "HIDDEN", count: 1, nodeTypes: { STICKY: 1 } },
	]);
});

await test("captureSelection: turns every kind of line break into one", () => {
	const document = captureSelection([
		{ id: "5:1", type: "TEXT", characters: "a\u2028b\u2029c\u0085d\ve\ff\r\ng\rh" },
	]);
	assert.deepStrictEqual(document.elements, [
		{ id: "5:1", kind: "text", parent: null, text: "a\nb\nc\nd\ne\nf\ng\nh" },
	]);
});

await test("captureSelection: writes a lone half of a surrogate pair as U+FFFD and keeps a pair whole", () => {
	const document = captureSelection([
		{ id: "5:2", type: "TEXT", characters: "a\uD800b\uDC00c\u{1F680}" },
	]);
	assert.deepStrictEqual(document.elements, [
		{ id: "5:2", kind: "text", parent: null, text: "a\uFFFDb\uFFFDc\u{1F680}" },
	]);
});

await test("captureSelection includes the visible sticky label and geometry and never reads a hidden name", () => {
	const bounds = { x: -10, y: 0, width: 64, height: 88 };
	const note = {
		id: "2:1",
		type: "STICKY",
		absoluteBoundingBox: bounds,
		text: { characters: "Path" },
		fills: [{ type: "SOLID", color: { r: 1, g: 0.5, b: 0 } }],
	};
	const hidden = {
		...note,
		id: "2:2",
		authorVisible: false,
		get authorName(): string {
			throw new Error("private");
		},
	};
	const capture = captureSelection([{ ...note, authorVisible: true, authorName: "Ada" }, hidden]);
	const expected = {
		id: "2:1",
		kind: "sticky",
		parent: null,
		text: "Path",
		color: "#FF8000",
		bounds,
	};
	assert.deepStrictEqual(capture.elements, [
		{ ...expected, displayedAuthor: "Ada" },
		{ ...expected, id: "2:2" },
	]);
});
