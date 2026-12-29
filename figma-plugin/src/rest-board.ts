/**
 * A FigJam board from Figma's REST API (`GET /v1/files/:key`) as harness nodes, so the harness can run the built
 * plugin over a real board's shape. REST gives a table as `TABLE_CELL` children with boxes, and the plugin API gives
 * rows and columns through `cellAt`: the grid comes from where the cells sit.
 * Only the fields that the fakes model are kept. The text stays in memory and is never printed.
 */

import { HOLDERS, SUBLAYERED, UNFILLED, type CellSpec, type NodeSpec } from "./figma-fake.ts";

type Fields = Readonly<Record<string, unknown>>;

function isFields(value: unknown): value is Fields {
	return typeof value === "object" && value !== null && !Array.isArray(value);
}

interface Box {
	readonly x: number;
	readonly y: number;
	readonly width: number;
	readonly height: number;
}

function boxOf(value: unknown): Box | undefined {
	if (!isFields(value)) {
		return undefined;
	}
	const { x, y, width, height } = value;
	return typeof x === "number" &&
		typeof y === "number" &&
		typeof width === "number" &&
		typeof height === "number"
		? { x, y, width, height }
		: undefined;
}

function textOf(value: unknown): string {
	return typeof value === "string" ? value : "";
}

interface RestNode {
	readonly id: string;
	readonly type: string;
	readonly characters: string | undefined;
	readonly box: Box | undefined;
	readonly children: readonly RestNode[];
}

/** One REST node and its subtree, or an error that names the first field that does not match the spec. */
function parseRestNode(value: unknown, at: string): RestNode {
	if (!isFields(value)) {
		throw new Error(`${at}: not a node`);
	}
	const { id, type, characters } = value;
	if (typeof id !== "string" || typeof type !== "string") {
		throw new Error(`${at}: a node needs an id and a type`);
	}
	const children = value.children ?? [];
	if (!Array.isArray(children)) {
		throw new Error(`${at} (${id}): children is not a list`);
	}
	return {
		id,
		type,
		characters: typeof characters === "string" ? characters : undefined,
		box: boxOf(value.absoluteBoundingBox),
		children: children.map((child: unknown, index) =>
			parseRestNode(child, `${at} (${id})/${index}`),
		),
	};
}

/** Cells of one row or column can sit a fraction of a canvas unit apart. */
const TOLERANCE = 1;

/** Each band of values whose neighbours lie within the tolerance, as its least value, in ascending order. */
function bands(values: readonly number[]): number[] {
	const sorted = [...values];
	sorted.sort((a, b) => a - b);
	const starts: number[] = [];
	let previous = Number.NEGATIVE_INFINITY;
	for (const value of sorted) {
		if (value - previous > TOLERANCE) {
			starts.push(value);
		}
		previous = value;
	}
	return starts;
}

/** The position of the band that holds the value. */
function bandOf(starts: readonly number[], value: number): number {
	return starts.filter((start) => start <= value).length - 1;
}

interface Grid {
	readonly rows: number;
	readonly columns: number;
	readonly at: ReadonlyMap<string, RestNode>;
}

/**
 * A table's cells by `row/column`, with the row and column counts read from where the cells sit. Null when a cell
 * has no box or the table has no cells.
 */
function grid(table: RestNode): Grid | null {
	const cells = table.children.filter((child) => child.type === "TABLE_CELL");
	const placed = cells.flatMap((cell) => (cell.box === undefined ? [] : [{ cell, box: cell.box }]));
	if (placed.length !== cells.length || cells.length === 0) {
		return null;
	}
	const rows = bands(placed.map(({ box }) => box.y));
	const columns = bands(placed.map(({ box }) => box.x));
	const at = new Map(
		placed.map(({ cell, box }) => [`${bandOf(rows, box.y)}/${bandOf(columns, box.x)}`, cell]),
	);
	return { rows: rows.length, columns: columns.length, at };
}

/** The table's cells by row and column, or an error that says why the cells form no full grid. */
function cellsOf(table: unknown): CellSpec[][] {
	const node = parseRestNode(table, "table");
	const cells = grid(node);
	if (cells === null) {
		throw new Error(`Table ${node.id}: a cell has no box`);
	}
	if (cells.at.size !== node.children.length) {
		throw new Error(`Table ${node.id}: two cells share a place`);
	}
	return Array.from({ length: cells.rows }, (_, row) =>
		Array.from({ length: cells.columns }, (__, column) => {
			const cell = cells.at.get(`${row}/${column}`);
			if (cell?.box === undefined) {
				throw new Error(`Table ${node.id}: the grid has a hole`);
			}
			return { text: cell.characters ?? "", width: cell.box.width, height: cell.box.height };
		}),
	);
}

function endOf(value: unknown): NodeSpec["connectorStart"] {
	if (!isFields(value)) {
		return undefined;
	}
	if (typeof value.endpointNodeId === "string") {
		return { endpointNodeId: value.endpointNodeId };
	}
	const { position } = value;
	return isFields(position) && typeof position.x === "number" && typeof position.y === "number"
		? { position: { x: position.x, y: position.y } }
		: undefined;
}

/** One REST node and its subtree as harness specs. A type that the fakes do not model keeps only its id and type. */
export function restNode(value: unknown): NodeSpec {
	if (!isFields(value) || typeof value.id !== "string" || typeof value.type !== "string") {
		throw new Error("A REST node needs an id and a type");
	}
	const { id, type } = value;
	const box = boxOf(value.absoluteBoundingBox);
	const children = Array.isArray(value.children) ? value.children : [];
	const fills = Array.isArray(value.fills)
		? value.fills.map((paint: unknown) => ({ type: isFields(paint) ? textOf(paint.type) : "" }))
		: [];
	return {
		id,
		type,
		name: textOf(value.name),
		visible: value.visible !== false,
		absoluteBoundingBox: box ?? null,
		...(type === "SECTION" ? { sectionContentsHidden: value.sectionContentsHidden === true } : {}),
		...(HOLDERS.has(type) ? { children: children.map((child: unknown) => restNode(child)) } : {}),
		...(type === "TEXT" ? { characters: textOf(value.characters) } : {}),
		...(SUBLAYERED.has(type) ? { text: textOf(value.characters) } : {}),
		...(type === "TABLE"
			? {
					cells: cellsOf(value),
					absoluteTransform: [
						[1, 0, box?.x ?? 0],
						[0, 1, box?.y ?? 0],
					],
				}
			: {}),
		...(type === "CONNECTOR"
			? { connectorStart: endOf(value.connectorStart), connectorEnd: endOf(value.connectorEnd) }
			: {}),
		...(UNFILLED.has(type) ? {} : { fills }),
	};
}

/** The nodes on the one page of a REST file (`GET /v1/files/:key`). */
export function restBoard(file: unknown): NodeSpec[] {
	const document = isFields(file) ? file.document : undefined;
	const pages: unknown = isFields(document) ? document.children : undefined;
	const page: unknown = Array.isArray(pages) && pages.length === 1 ? pages.at(0) : undefined;
	const nodes: unknown = isFields(page) ? page.children : undefined;
	if (!Array.isArray(nodes)) {
		throw new Error("The file needs exactly one page");
	}
	return nodes.map((node: unknown) => restNode(node));
}
