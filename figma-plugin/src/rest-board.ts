/**
 * A FigJam board from Figma's REST API (`GET /v1/files/:key`) as harness nodes, so the harness can run the built
 * plugin over a real board's shape. REST gives a table as `TABLE_CELL` children with boxes, and the plugin API gives
 * rows and columns through `cellAt`: the grid comes from where the cells sit, as `rest-oracle.ts` reads it.
 * Only the fields that the fakes model are kept. The text stays in memory and is never printed.
 */

import { HOLDERS, SUBLAYERED, UNFILLED, type CellSpec, type NodeSpec } from "./figma-fake.ts";
import { grid, parseRestNode } from "./rest-oracle.ts";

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

/** The table's cells by row and column, or an error that says why the cells form no full grid. */
function cellsOf(table: unknown): CellSpec[][] {
	const node = parseRestNode(table);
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
