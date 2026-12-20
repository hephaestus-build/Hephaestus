/**
 * Synthetic boards for the harness. Each has the shape of a case that real FigJam boards showed, with made-up text:
 * a journey map is a section with one grid of 8 rows (a header row and 7 lanes) and phases as columns, notes on its
 * cells, a connector, a hidden note and a group.
 */

import type { CellSpec, NodeSpec } from "./figma-fake.ts";

const CELL_WIDTH = 160;
const CELL_HEIGHT = 120;
const NOTE = 80;

/** A table with its origin at (x, y), each cell sized, and the header texts in its first row and column. */
export function table(
	id: string,
	x: number,
	y: number,
	rows: readonly (readonly string[])[],
): NodeSpec {
	const cells = rows.map((row) =>
		row.map((text): CellSpec => ({ text, width: CELL_WIDTH, height: CELL_HEIGHT })),
	);
	return {
		id,
		type: "TABLE",
		cells,
		absoluteBoundingBox: {
			x,
			y,
			width: CELL_WIDTH * (rows[0]?.length ?? 0),
			height: CELL_HEIGHT * rows.length,
		},
		absoluteTransform: [
			[1, 0, x],
			[0, 1, y],
		],
	};
}

/** A sticky note whose centre is the centre of the table's cell at (row, column). */
export function noteOn(
	id: string,
	text: string,
	origin: { readonly x: number; readonly y: number },
	row: number,
	column: number,
): NodeSpec {
	return {
		id,
		type: "STICKY",
		text,
		absoluteBoundingBox: {
			x: origin.x + column * CELL_WIDTH + (CELL_WIDTH - NOTE) / 2,
			y: origin.y + row * CELL_HEIGHT + (CELL_HEIGHT - NOTE) / 2,
			width: NOTE,
			height: NOTE,
		},
	};
}

function note(id: string, text: string, x: number, y: number): NodeSpec {
	return { id, type: "STICKY", text, absoluteBoundingBox: { x, y, width: NOTE, height: NOTE } };
}

const PHASES = ["", "Discover", "Choose", "Use", "Return", "Share"];
const LANES = ["Doing", "Thinking", "Feeling", "Touchpoints", "Pain points", "Ideas", "Owner"];

/** A journey map: a section with an 8 × 6 grid, four notes on cells, a shape, a connector, a group and a hidden note. */
export function journeyMap(prefix = "1"): NodeSpec {
	const origin = { x: 40, y: 80 };
	const grid = table(`${prefix}:2`, origin.x, origin.y, [
		PHASES,
		...LANES.map((lane, row) => [
			lane,
			...PHASES.slice(1).map((_, column) =>
				(row + column) % 3 === 0 ? "" : `Step ${row + 1}.${column + 1}`,
			),
		]),
	]);
	return {
		id: `${prefix}:1`,
		type: "SECTION",
		name: "Journey map",
		children: [
			grid,
			noteOn(`${prefix}:3`, "Finds the shop online", origin, 1, 1),
			noteOn(`${prefix}:4`, "Compares two offers", origin, 1, 2),
			noteOn(`${prefix}:5`, "Unsure about the price", origin, 3, 2),
			{
				id: `${prefix}:6`,
				type: "SHAPE_WITH_TEXT",
				text: "Decision",
				absoluteBoundingBox: { x: origin.x + 1000, y: origin.y, width: 120, height: 80 },
			},
			{
				id: `${prefix}:7`,
				type: "CONNECTOR",
				text: "leads to",
				connectorStart: { endpointNodeId: `${prefix}:4` },
				connectorEnd: { endpointNodeId: `${prefix}:6` },
			},
			{ ...note(`${prefix}:8`, "Draft idea", origin.x + 1000, origin.y + 200), visible: false },
			{
				id: `${prefix}:9`,
				type: "GROUP",
				children: [
					noteOn(`${prefix}:10`, "Asks a friend", origin, 6, 4),
					noteOn(`${prefix}:11`, "Shares a photo", origin, 6, 5),
				],
			},
			{ id: `${prefix}:12`, type: "TEXT", characters: "Persona: a first-time buyer" },
		],
	};
}

/** A section with a 2 × 2 table and two notes, one of them on a cell. */
export function tableInSection(prefix = "2"): NodeSpec {
	const origin = { x: 2000, y: 80 };
	return {
		id: `${prefix}:1`,
		type: "SECTION",
		name: "Table in a section",
		children: [
			table(`${prefix}:2`, origin.x, origin.y, [
				["North", "South"],
				["East", "West"],
			]),
			noteOn(`${prefix}:3`, "On a cell", origin, 1, 1),
			note(`${prefix}:4`, "Beside the table", origin.x + 400, origin.y),
		],
	};
}

/** A section that FigJam hides ("Hide section"), with two notes. */
export function hiddenSection(prefix = "3"): NodeSpec {
	return {
		id: `${prefix}:1`,
		type: "SECTION",
		name: "Hidden section",
		sectionContentsHidden: true,
		children: [
			note(`${prefix}:2`, "Hidden one", 3000, 80),
			note(`${prefix}:3`, "Hidden two", 3100, 80),
		],
	};
}

/** A section in a section: a note in each, and a table in the inner one. */
export function nestedSections(prefix = "4"): NodeSpec {
	return {
		id: `${prefix}:1`,
		type: "SECTION",
		name: "Outer",
		children: [
			note(`${prefix}:2`, "Outer note", 4000, 80),
			{
				id: `${prefix}:3`,
				type: "SECTION",
				name: "Inner",
				children: [
					note(`${prefix}:4`, "Inner note", 4000, 300),
					table(`${prefix}:5`, 4200, 300, [
						["Left", "Right"],
						["Up", "Down"],
					]),
				],
			},
		],
	};
}

/** A table on the canvas, outside any section. */
export function looseTable(prefix = "5"): NodeSpec {
	return table(`${prefix}:1`, 5000, 80, [
		["Stage", "Plan", "Build"],
		["Goal", "Agree on the scope", "Ship the first slice"],
		["Risk", "No clear owner", "Late feedback"],
	]);
}

/** Every board, each on the canvas once. */
export function boards(): NodeSpec[] {
	return [journeyMap(), tableInSection(), hiddenSection(), nestedSections(), looseTable()];
}
