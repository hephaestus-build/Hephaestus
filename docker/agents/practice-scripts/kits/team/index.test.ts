import assert from "node:assert/strict";
import { test, type TestContext } from "node:test";

import { createWork } from "../../lib/work.ts";
import type { BoardTableView, BoardTreeNode } from "./index.ts";
import { boardRecordSchema } from "./records.ts";

const item = {
	id: "9223372036854775807",
	sourceId: "9007199254740993",
	kind: "team.board",
	versionId: "0b6cf3a5-3e4e-4c3f-9d0a-6d2f1b8e1c11",
	sequence: 2,
};

const at = (firstLine: number, lastLine = firstLine) => ({ firstLine, lastLine });

/** A 2 × 2 table with a header row and column, a note in one cell, one over the table in no cell, and one off it. */
interface Staged {
	text: string;
	elements: Record<string, unknown>[];
	limitations: { code: string; count: number }[];
}

function board(over = "Bring your own cup", off = "Deposit machine"): Staged {
	return {
		text: "snapshot/main.txt",
		elements: [
			{
				id: "8:1",
				parent: null,
				...at(1),
				kind: "table",
				rows: 2,
				columns: 2,
				headerRow: true,
				headerColumn: true,
			},
			{ id: "8:1/0/0", parent: "8:1", ...at(2), kind: "cell", row: 0, column: 0, text: "Phase" },
			{ id: "8:1/0/1", parent: "8:1", ...at(3), kind: "cell", row: 0, column: 1, text: "Use" },
			{ id: "8:1/1/0", parent: "8:1", ...at(4), kind: "cell", row: 1, column: 0, text: "Gains" },
			{ id: "8:1/1/1", parent: "8:1", ...at(5), kind: "cell", row: 1, column: 1, text: "" },
			{
				id: "8:2",
				parent: null,
				...at(6),
				kind: "sticky",
				text: "Refunds",
				cell: "8:1/1/1",
				tables: [],
			},
			{
				id: "8:3",
				parent: null,
				...at(7),
				kind: "sticky",
				text: over,
				cell: null,
				tables: ["8:1"],
			},
			{ id: "8:4", parent: null, ...at(8), kind: "shape", text: off, cell: null, tables: [] },
			{
				id: "8:5",
				parent: null,
				...at(9),
				kind: "connector",
				text: "",
				from: { end: "element", element: "8:2" },
				to: { end: "free" },
			},
			{
				id: "8:6",
				parent: null,
				...at(10),
				kind: "connector",
				text: "returns to",
				from: { end: "outside" },
				to: { end: "element", element: "8:4" },
			},
		],
		limitations: [{ code: "HIDDEN", count: 1 }],
	};
}

function text(over = "Bring your own cup", off = "Deposit machine") {
	return [
		"Table, 2 rows × 2 columns",
		"Row 1, column 1: Phase",
		"Row 1, column 2: Use",
		"Row 2, column 1: Gains",
		"Gains × Use: 1 note",
		"Sticky note in Gains × Use: Refunds",
		`Sticky note: ${over}`,
		`Shape: ${off}`,
		"Connector from “Refunds” to nothing",
		"Connector “returns to” from outside the selection to “Deposit machine”",
	].join("\n");
}

function staged(_t: TestContext, boardJson: unknown, snapshot: string | null, kind = "team.board") {
	const read = new Set<string>();
	const work = createWork(
		kind,
		"Board",
		{},
		{
			primary: null,
			item: { ...item, kind },
			itemEvidence: {
				path: "context/snapshot/main.txt",
				line: 1,

				quote: snapshot?.split("\n")[0] ?? "",
			},
			diff: null,
			markChange: () => undefined,
			mark: (path) => {
				read.add(path);
			},
			record: async (name) => {
				let contents = snapshot;
				if (name === "board.json") {
					contents = boardJson === null ? null : JSON.stringify(boardJson);
				}
				return contents === null ? null : { path: `context/${name}`, text: contents };
			},
			file: async () => null,
			grep: async () => [],
			parts: async () => [],
		},
	);
	return { work, read };
}

function captured<T>(value: T | null): T {
	assert.notEqual(value, null);
	if (value === null) {
		throw new Error("The board is absent.");
	}
	return value;
}

async function unavailable(promise: Promise<unknown>, message: RegExp) {
	await assert.rejects(promise, (error: unknown) => {
		assert.ok(error instanceof Error, String(error));
		assert.deepEqual(error.cause, { reason: "NOT_CAPTURED", message: error.message });
		assert.match(error.message, message);
		return true;
	});
}

void test("the board item record matches the server's contract and keeps bigint ids", () => {
	assert.deepEqual(boardRecordSchema.parse(item), item);
	const design = { ...item, kind: "design.board" };
	assert.deepEqual(boardRecordSchema.parse(design), design);
	assert.equal(boardRecordSchema.safeParse({ ...item, id: 1 }).success, false);
	assert.equal(boardRecordSchema.safeParse({ ...item, kind: "docs.document" }).success, false);
});

void test("the team kit refuses a kind other than a board", async (t) => {
	const { work } = staged(t, board(), text(), "docs.document");
	assert.throws(() => work.as("team.board"), /asks for team.board, but the work is docs.document/u);
});

void test("the team kit reads a board that a member captured as it reads a team's board", async (t) => {
	const { work } = staged(t, board(), text(), "design.board");
	const view = work.as("design.board");
	const elements = captured(await view.elements());
	assert.equal(view.record.kind, "design.board");
	assert.equal(elements.length, 10);
});

void test("the team kit reads the board as typed records and cites an element's lines in the text", async (t) => {
	const { work, read } = staged(t, board(), text());
	const view = work.as("team.board");
	const elements = captured(await view.elements());

	assert.deepEqual(
		elements.map((element) => element.id),
		["8:1", "8:1/0/0", "8:1/0/1", "8:1/1/0", "8:1/1/1", "8:2", "8:3", "8:4", "8:5", "8:6"],
	);
	const tree = captured(await view.tree());
	assert.deepEqual(
		tree.map((node) => [node.element.id, node.children.map((child) => child.element.id)]),
		[
			["8:1", ["8:1/0/0", "8:1/0/1", "8:1/1/0", "8:1/1/1"]],
			["8:2", []],
			["8:3", []],
			["8:4", []],
			["8:5", []],
			["8:6", []],
		],
	);

	const tables = captured(await view.tables());
	const table = tables.get("8:1");
	assert.ok(table !== undefined);
	assert.deepEqual([table.rows, table.columns], [2, 2]);
	assert.deepEqual(
		table.cells.map((placed) => ({
			at: [placed.row, placed.column],
			cell: placed.cell.text,
			header: [placed.inHeaderRow, placed.inHeaderColumn],
			notes: placed.notes.map((note) => note.text),
		})),
		[
			{ at: [0, 0], cell: "Phase", header: [true, true], notes: [] },
			{ at: [0, 1], cell: "Use", header: [true, false], notes: [] },
			{ at: [1, 0], cell: "Gains", header: [false, true], notes: [] },
			{ at: [1, 1], cell: "", header: [false, false], notes: ["Refunds"] },
		],
	);
	assert.equal(table.cellAt(1, 1)?.cell.id, "8:1/1/1");
	assert.equal(table.cellAt(2, 0), null);
	assert.deepEqual(
		table.unplaced.map((note) => note.id),
		["8:3"],
	);
	assert.equal(tables.get("8:2"), undefined);

	const connections = captured(await view.connections());
	assert.deepEqual(
		connections.map(({ connector, from, to }) => [
			connector.id,
			from.end === "element" ? from.element.id : from.end,
			to.end === "element" ? to.element.id : to.end,
		]),
		[
			["8:5", "8:2", "free"],
			["8:6", "outside", "8:4"],
		],
	);
	assert.deepEqual(await view.limitations(), [{ code: "HIDDEN", count: 1 }]);

	const note = elements[5];
	assert.ok(note !== undefined);
	assert.deepEqual(note.evidence, {
		path: "context/snapshot/main.txt",
		line: 6,

		quote: "Sticky note in Gains × Use: Refunds",
	});
	assert.deepEqual([...read], ["context/board.json", "context/snapshot/main.txt"]);
	assert.equal(Object.isFrozen(table.cells), true);
});

const ids = (nodes: readonly BoardTreeNode[]): unknown =>
	nodes.map((node) => [node.element.id, ids(node.children)]);

const grid = (table: BoardTableView | undefined) =>
	table?.cells.map((placed) => [
		placed.row,
		placed.column,
		placed.cell.id,
		placed.notes.map((note) => note.id),
	]);

/**
 * R17: every relation comes from the document's ids, never from a text. A note whose text reads like a cell label, a
 * header, a label line or a cell id changes no record but its own text.
 */
void test("a note whose text imitates a cell label, header, label line or cell id changes no record", async (t) => {
	const shape = async (over: string, off: string) => {
		const { work } = staged(t, board(over, off), text(over, off));
		const view = work.as("team.board");
		const tables = captured(await view.tables());
		const table = tables.get("8:1");
		const elements = captured(await view.elements());
		const connections = captured(await view.connections());
		return {
			elements: elements.map(({ id, parent, firstLine, lastLine, kind }) => [
				id,
				parent,
				firstLine,
				lastLine,
				kind,
			]),
			tree: ids(captured(await view.tree())),
			grid: grid(table),
			cells: table?.cells.map((placed) => placed.cell.text),
			unplaced: table?.unplaced.map((note) => note.id),
			connectors: connections.map(({ from, to }) => [
				from.end === "element" ? from.element.id : from.end,
				to.end === "element" ? to.element.id : to.end,
			]),
			limitations: await view.limitations(),
		};
	};
	const plain = await shape("Bring your own cup", "Deposit machine");
	for (const imitation of [
		"Row 2, column 2: Refunds",
		"Gains × Use: Refunds",
		"Sticky note in Gains × Use: Refunds",
		"Phase",
		"Use",
		"8:1/1/1",
		"8:1/0/0",
		"Table, 2 rows × 2 columns",
	]) {
		assert.deepEqual(await shape(imitation, imitation), plain, imitation);
	}
});

/**
 * A table declares its size, and the board can hold one cell of it. The kit's work follows the cells and notes that
 * the board holds, never the declared size.
 */
void test("a table with a huge declared size and one cell reads as that one cell", async (t) => {
	const huge = {
		text: "snapshot/main.txt",
		elements: [
			{
				id: "8:1",
				parent: null,
				...at(1),
				kind: "table",
				rows: 100_000,
				columns: 100_000,
				headerRow: true,
				headerColumn: false,
			},
			{
				id: "8:1/99999/7",
				parent: "8:1",
				...at(2),
				kind: "cell",
				row: 99_999,
				column: 7,
				text: "Last",
			},
			{
				id: "8:2",
				parent: null,
				...at(3),
				kind: "sticky",
				text: "Here",
				cell: "8:1/99999/7",
				tables: [],
			},
			{
				id: "8:3",
				parent: null,
				...at(4),
				kind: "text",
				text: "Over",
				cell: null,
				tables: ["8:1"],
			},
		],
		limitations: [],
	};
	const { work } = staged(t, huge, "Table\nLast\nHere\nOver");
	const tables = captured(await work.as("team.board").tables());
	const table = tables.get("8:1");
	assert.ok(table !== undefined);
	assert.deepEqual([table.rows, table.columns], [100_000, 100_000]);
	assert.deepEqual(
		table.cells.map((placed) => [
			placed.row,
			placed.column,
			placed.cell.id,
			placed.inHeaderRow,
			placed.notes.map((note) => note.id),
		]),
		[[99_999, 7, "8:1/99999/7", false, ["8:2"]]],
	);
	assert.equal(table.cellAt(99_999, 7)?.cell.text, "Last");
	assert.equal(table.cellAt(0, 0), null);
	assert.deepEqual(
		table.unplaced.map((note) => note.id),
		["8:3"],
	);
});

/** The server accepts a table of no rows or no columns, so the kit reads one too: it holds no cell. */
void test("a table of no rows or no columns reads as a table without cells", async (t) => {
	const empty = {
		text: "snapshot/main.txt",
		elements: [
			{
				id: "8:1",
				parent: null,
				...at(1),
				kind: "table",
				rows: 0,
				columns: 3,
				headerRow: false,
				headerColumn: false,
			},
			{
				id: "8:2",
				parent: null,
				...at(2),
				kind: "table",
				rows: 2,
				columns: 0,
				headerRow: true,
				headerColumn: true,
			},
		],
		limitations: [],
	};
	const { work } = staged(t, empty, "Table\nTable");
	const view = work.as("team.board");
	const tables = captured(await view.tables());
	for (const id of ["8:1", "8:2"]) {
		const table = tables.get(id);
		assert.ok(table !== undefined, id);
		assert.deepEqual(table.cells, [], id);
		assert.equal(table.cellAt(0, 0), null, id);
	}
	const outside = staged(
		t,
		{
			...empty,
			elements: [
				...empty.elements,
				{ id: "8:1/0/0", parent: "8:1", ...at(2), kind: "cell", row: 0, column: 0, text: "" },
			],
		},
		"Table\nTable",
	);
	await unavailable(outside.work.as("team.board").elements(), /outside its table/u);
});

void test("a board that was not captured or does not hold together stops the script as unavailable", async (t) => {
	const absent = staged(t, null, text());
	assert.equal(await absent.work.as("team.board").elements(), null);
	const textless = staged(t, board(), null);
	assert.equal(await textless.work.as("team.board").tables(), null);
	const broken = (index: number, change: Record<string, unknown>) => {
		const value = board();
		value.elements[index] = { ...value.elements[index], ...change };
		return value;
	};
	const twice = board();
	twice.elements.push({ ...twice.elements[7], ...at(8) });
	for (const [value, reason] of [
		[{ ...board(), author: "Sam" }, /not valid: at/u],
		[broken(5, { cell: "9:9" }), /names a cell/u],
		[broken(6, { tables: ["8:2"] }), /names a table/u],
		[broken(6, { tables: ["8:1", "8:1"] }), /table twice/u],
		[broken(5, { tables: ["8:1"] }), /in a cell and over/u],
		[broken(1, { parent: null }), /a table holds cells only/u],
		[broken(5, { parent: "8:1" }), /a table holds cells only/u],
		[broken(2, { row: 0, column: 0 }), /shares its position/u],
		[broken(2, { column: 2 }), /outside its table/u],
		[broken(2, { row: 2 }), /outside its table/u],
		[broken(0, { parent: "8:4" }), /parent before/u],
		[twice, /twice/u],
		[broken(8, { to: { end: "element", element: "9:9" } }), /does not hold/u],
		[broken(9, at(11)), /ends after the text/u],
		[broken(9, at(10, 9)), /ends before it starts/u],
	] as const) {
		const { work } = staged(t, value, text());
		await unavailable(work.as("team.board").elements(), reason);
	}
});
