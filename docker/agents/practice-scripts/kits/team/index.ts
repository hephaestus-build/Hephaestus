import {
	captureFailure,
	readRecordJson,
	type ScriptContext,
} from "../../lib/core/practice-script.ts";
import { boardRecordSchema, stagedBoardSchema, type StagedBoard } from "./records.ts";

/** The record that the server stages beside the snapshot's text, for scripts only: a citation names the text. */
const BOARD = "board.json";

export type BoardElement = StagedBoard["elements"][number];
export type BoardSection = Extract<BoardElement, { kind: "section" }>;
export type BoardTable = Extract<BoardElement, { kind: "table" }>;
export type BoardCell = Extract<BoardElement, { kind: "cell" }>;
export type BoardNote = Extract<BoardElement, { kind: "sticky" | "shape" | "text" }>;
export type BoardConnector = Extract<BoardElement, { kind: "connector" }>;

/** An element and the elements that it holds, in board order. */
export interface BoardTreeNode {
	readonly element: BoardElement;
	readonly children: readonly BoardTreeNode[];
}

/** One position of a table's grid: the cell there, if the board holds it, and the notes placed in it. */
export interface BoardTableCell {
	readonly row: number;
	readonly column: number;
	readonly cell: BoardCell | null;
	readonly inHeaderRow: boolean;
	readonly inHeaderColumn: boolean;
	readonly notes: readonly BoardNote[];
}

/** A table by row and column, and the notes that lie on it in no one cell. */
export interface BoardTableView {
	readonly table: BoardTable;
	readonly rows: readonly (readonly BoardTableCell[])[];
	readonly unplaced: readonly BoardNote[];
}

/** Where a connector ends: at an element, attached to nothing, or at something outside the board. */
export type BoardEnd =
	| { readonly end: "element"; readonly element: BoardElement }
	| { readonly end: "free" }
	| { readonly end: "outside" };

export interface BoardConnection {
	readonly connector: BoardConnector;
	readonly from: BoardEnd;
	readonly to: BoardEnd;
}

interface Board {
	text: string;
	elements: readonly BoardElement[];
	tree: readonly BoardTreeNode[];
	tables: ReadonlyMap<string, BoardTableView>;
	connections: readonly BoardConnection[];
	limitations: StagedBoard["limitations"];
}

/** The records while the board is assembled; a script reads them as the readonly views above. */
interface TreeNode {
	element: BoardElement;
	children: TreeNode[];
}
interface GridCell {
	row: number;
	column: number;
	cell: BoardCell | null;
	inHeaderRow: boolean;
	inHeaderColumn: boolean;
	notes: BoardNote[];
}

const invalid = (reason: string) =>
	captureFailure("unavailable", `the board of this version is not valid: ${reason}`);

/**
 * The board, with every relation checked against the ids the document gave. No relation is read from a text, so a
 * note that reads like a cell label or a header changes no record.
 */
function assemble(staged: StagedBoard): Board {
	const byId = new Map<string, BoardElement>();
	const nodes = new Map<string, TreeNode>();
	const roots: TreeNode[] = [];
	const grid = new Map<string, GridCell[][]>();
	const unplaced = new Map<string, BoardNote[]>();
	for (const element of staged.elements) {
		if (byId.has(element.id)) {
			throw invalid(`element ${element.id} is there twice`);
		}
		if (element.firstLine > element.lastLine) {
			throw invalid(`element ${element.id} ends before it starts`);
		}
		const parent = element.parent === null ? undefined : byId.get(element.parent);
		if (element.parent !== null && parent === undefined) {
			throw invalid(`element ${element.id} names a parent before the board holds it`);
		}
		if ((element.kind === "cell") !== (parent?.kind === "table")) {
			throw invalid(
				`element ${element.id}: a table holds cells only, and a cell sits in a table only`,
			);
		}
		byId.set(element.id, element);
		const node: TreeNode = { element, children: [] };
		nodes.set(element.id, node);
		(element.parent === null ? roots : (nodes.get(element.parent)?.children ?? roots)).push(node);
		if (element.kind === "table") {
			grid.set(
				element.id,
				[...Array.from({ length: element.rows }).keys()].map((row) =>
					[...Array.from({ length: element.columns }).keys()].map((column) => ({
						row,
						column,
						cell: null,
						inHeaderRow: element.headerRow && row === 0,
						inHeaderColumn: element.headerColumn && column === 0,
						notes: [],
					})),
				),
			);
			unplaced.set(element.id, []);
		}
		if (element.kind === "cell" && element.parent !== null) {
			const position = grid.get(element.parent)?.[element.row]?.[element.column];
			if (position === undefined || position.cell !== null) {
				throw invalid(`cell ${element.id} is outside its table or shares its position`);
			}
			position.cell = element;
		}
	}
	const cellAt = new Map<string, GridCell>();
	for (const rows of grid.values()) {
		for (const position of rows.flat()) {
			if (position.cell !== null) {
				cellAt.set(position.cell.id, position);
			}
		}
	}
	const connections: BoardConnection[] = [];
	const end = (connector: BoardConnector, at: BoardConnector["from"]): BoardEnd => {
		if (at.end !== "element") {
			return { end: at.end };
		}
		const element = byId.get(at.element);
		if (element === undefined) {
			throw invalid(`connector ${connector.id} ends at an element that the board does not hold`);
		}
		return { end: "element", element };
	};
	for (const element of staged.elements) {
		if (element.kind === "connector") {
			connections.push({
				connector: element,
				from: end(element, element.from),
				to: end(element, element.to),
			});
		} else if (element.kind === "sticky" || element.kind === "shape" || element.kind === "text") {
			if (element.cell !== null && element.tables.length > 0) {
				throw invalid(`note ${element.id} is in a cell and over a table in no cell`);
			}
			if (element.cell !== null) {
				const position = cellAt.get(element.cell);
				if (position === undefined) {
					throw invalid(`note ${element.id} names a cell that the board does not hold`);
				}
				position.notes.push(element);
			}
			if (new Set(element.tables).size !== element.tables.length) {
				throw invalid(`note ${element.id} names a table twice`);
			}
			for (const table of element.tables) {
				const notes = unplaced.get(table);
				if (notes === undefined) {
					throw invalid(`note ${element.id} names a table that the board does not hold`);
				}
				notes.push(element);
			}
		}
	}
	const tables = new Map<string, BoardTableView>();
	for (const [id, rows] of grid) {
		const table = byId.get(id);
		if (table?.kind === "table") {
			tables.set(id, { table, rows, unplaced: unplaced.get(id) ?? [] });
		}
	}
	return deepFreeze({
		text: staged.text,
		elements: staged.elements,
		tree: roots,
		tables,
		connections,
		limitations: staged.limitations,
	});
}

/** Records shared by every call stay as the board gave them, whatever a script does with one. */
function deepFreeze<T>(value: T, seen = new Set<unknown>()): T {
	if (typeof value !== "object" || value === null || seen.has(value)) {
		return value;
	}
	seen.add(value);
	if (value instanceof Map) {
		for (const entry of value.values()) {
			deepFreeze(entry, seen);
		}
	} else {
		for (const entry of Object.values(value)) {
			deepFreeze(entry, seen);
		}
	}
	return Object.freeze(value);
}

async function readBoard(evidence: Pick<ScriptContext["evidence"], "record">): Promise<Board> {
	const json = await readRecordJson(evidence, BOARD);
	if (json === null) {
		throw captureFailure("unavailable", "the board of this version was not captured");
	}
	const parsed = stagedBoardSchema.safeParse(json);
	if (!parsed.success) {
		throw invalid(`at ${parsed.error.issues[0]?.path.join(".") ?? ""}`);
	}
	// The board holds the text's elements, so a script that reads it reads the source: the text's read says so.
	const text = await evidence.record(parsed.data.text);
	if (text.status === "ABSENT") {
		throw captureFailure("unavailable", "the text of this version's board was not captured");
	}
	const lines = text.text.split("\n").length;
	const outside = parsed.data.elements.find((element) => element.lastLine > lines);
	if (outside !== undefined) {
		throw invalid(`element ${outside.id} ends after the text`);
	}
	return assemble(parsed.data);
}

/**
 * The board view of a team's submitted version, as typed records. Another kind stops the script with an error: a
 * script states what it can review. A citation names the lines of an element in the snapshot's text, never the
 * records.
 */
export function team<C extends Pick<ScriptContext, "kind" | "item" | "evidence">>(ctx: C) {
	if (ctx.kind !== "team.board") {
		throw new Error("the script uses the wrong domain kit");
	}
	const item = boardRecordSchema.safeParse(ctx.item);
	if (!item.success) {
		const at = item.error.issues[0]?.path.join(".") ?? "";
		throw captureFailure("unavailable", `the record of this team.board is not valid at ${at}`);
	}
	let board: Promise<Board> | undefined;
	const read = async () => (board ??= readBoard(ctx.evidence));
	const field = async <K extends keyof Board>(key: K): Promise<Board[K]> => {
		const loaded = await read();
		return loaded[key];
	};
	return {
		...ctx,
		kind: "team.board" as const,
		item: item.data,
		/** Every element, in board order. */
		elements: async (): Promise<readonly BoardElement[]> => field("elements"),
		/** The elements that no other element holds, each with what it holds. */
		tree: async (): Promise<readonly BoardTreeNode[]> => field("tree"),
		/** The table with this id by row and column, or null when the board holds no such table. */
		table: async (id: string): Promise<BoardTableView | null> => {
			const tables = await field("tables");
			return tables.get(id) ?? null;
		},
		/** Every connector with its two ends. */
		connectors: async (): Promise<readonly BoardConnection[]> => field("connections"),
		/** What the capture left out of the board, by code: a script that finds nothing does not know it is absent. */
		limitations: async (): Promise<StagedBoard["limitations"]> => field("limitations"),
		/** A citation of the element's lines in the snapshot's text. */
		cite: async (element: Pick<BoardElement, "firstLine" | "lastLine">) => {
			const text = await field("text");
			return ctx.evidence.citeRecord(text, element.firstLine, element.lastLine);
		},
	};
}
