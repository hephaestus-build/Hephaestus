/**
 * An oracle independent of the plugin API: Figma's REST API reads the same fixture file, and each recorded capture
 * must agree with it. The REST API gives a FigJam table as its `TABLE_CELL` children, each with `characters` and
 * `absoluteBoundingBox`, and no row or column count (`@figma/rest-api-spec`, `TableNode` and `TableCellNode`).
 */

import type { CapturedElement } from "./capture.ts";

/** The REST node fields the oracle reads, validated from the response. */
export interface RestNode {
	readonly id: string;
	readonly type: string;
	readonly name: string;
	readonly visible: boolean;
	readonly sectionContentsHidden: boolean;
	readonly characters: string | undefined;
	readonly box: { readonly x: number; readonly y: number } | undefined;
	readonly connectorStart: string | undefined;
	readonly connectorEnd: string | undefined;
	readonly children: readonly RestNode[];
}

/** The recording fields the oracle reads: where the selection is, and what the plugin captured from it. */
export interface RecordedCapture {
	/** The id of each selected node. A selected table cell has no id, so its table's id stands for it. */
	readonly roots: readonly string[];
	readonly elements: readonly CapturedElement[];
}

function isRecord(value: unknown): value is Record<string, unknown> {
	return typeof value === "object" && value !== null && !Array.isArray(value);
}

function stringField(value: Record<string, unknown>, key: string): string | undefined {
	const field = value[key];
	return typeof field === "string" ? field : undefined;
}

function endpoint(value: unknown): string | undefined {
	return isRecord(value) ? stringField(value, "endpointNodeId") : undefined;
}

/** One REST node and its subtree, or an error that names the first field that does not match the spec. */
export function parseRestNode(value: unknown, at = "document"): RestNode {
	if (!isRecord(value)) {
		throw new Error(`${at}: not a node`);
	}
	const id = stringField(value, "id");
	const type = stringField(value, "type");
	if (id === undefined || type === undefined) {
		throw new Error(`${at}: a node needs an id and a type`);
	}
	const box = value.absoluteBoundingBox;
	const children = value.children ?? [];
	if (!Array.isArray(children)) {
		throw new Error(`${at} (${id}): children is not a list`);
	}
	return {
		id,
		type,
		name: stringField(value, "name") ?? "",
		visible: value.visible !== false,
		sectionContentsHidden: value.sectionContentsHidden === true,
		characters: stringField(value, "characters"),
		box:
			isRecord(box) && typeof box.x === "number" && typeof box.y === "number"
				? { x: box.x, y: box.y }
				: undefined,
		connectorStart: endpoint(value.connectorStart),
		connectorEnd: endpoint(value.connectorEnd),
		children: children.map((child: unknown, index) =>
			parseRestNode(child, `${at} (${id})/${index}`),
		),
	};
}

/** The document of each requested node in a `GET /v1/files/:key/nodes` response. A node Figma did not find is null. */
export function parseNodesResponse(value: unknown): ReadonlyMap<string, RestNode | null> {
	if (!isRecord(value) || !isRecord(value.nodes)) {
		throw new Error("The response has no nodes");
	}
	return new Map(
		Object.entries(value.nodes).map(([id, entry]) => [
			id,
			isRecord(entry) ? parseRestNode(entry.document, id) : null,
		]),
	);
}

/** The same line breaks as the capture: every break that Java's `\R` matches becomes `\n`. */
function lines(value: string): string {
	return value.split(/\r\n|[\n\v\f\r\u0085\u2028\u2029]/u).join("\n");
}

interface Placed {
	readonly node: RestNode;
	readonly hidden: boolean;
}

/** Each node below the roots, and whether Figma shows it: a hidden node or the contents of a hidden section do not. */
function placeAll(roots: readonly RestNode[]): ReadonlyMap<string, Placed> {
	const placed = new Map<string, Placed>();
	const walk = (node: RestNode, hidden: boolean) => {
		const self = hidden || !node.visible;
		placed.set(node.id, { node, hidden: self });
		for (const child of node.children) {
			walk(child, self || node.sectionContentsHidden);
		}
	};
	for (const root of roots) {
		walk(root, false);
	}
	return placed;
}

/** The distinct rounded values, in ascending order. */
function bands(values: readonly number[]): number[] {
	const distinct = [...new Set(values.map((value) => Math.round(value)))];
	distinct.sort((a, b) => a - b);
	return distinct;
}

interface Grid {
	readonly rows: number;
	readonly columns: number;
	readonly at: ReadonlyMap<string, RestNode>;
}

/** A table's cells by `row/column`, with the row and column counts read from where the cells sit. */
function grid(table: RestNode): Grid | null {
	const cells = table.children.filter((child) => child.type === "TABLE_CELL");
	const placed = cells.flatMap((cell) => (cell.box === undefined ? [] : [{ cell, box: cell.box }]));
	if (placed.length !== cells.length || cells.length === 0) {
		return null;
	}
	const rows = bands(placed.map(({ box }) => box.y));
	const columns = bands(placed.map(({ box }) => box.x));
	const at = new Map(
		placed.map(({ cell, box }) => [
			`${rows.indexOf(Math.round(box.y))}/${columns.indexOf(Math.round(box.x))}`,
			cell,
		]),
	);
	return { rows: rows.length, columns: columns.length, at };
}

const KINDS: Readonly<Record<string, string>> = {
	section: "SECTION",
	table: "TABLE",
	sticky: "STICKY",
	shape: "SHAPE_WITH_TEXT",
	text: "TEXT",
	connector: "CONNECTOR",
};

type Element<K extends CapturedElement["kind"]> = Extract<CapturedElement, { kind: K }>;

function checkCell(element: Element<"cell">, placed: ReadonlyMap<string, Placed>): string[] {
	const table = placed.get(element.parent);
	const cell =
		table === undefined ? undefined : grid(table.node)?.at.get(`${element.row}/${element.column}`);
	if (cell === undefined) {
		return [`${element.id}: REST has no cell at row ${element.row}, column ${element.column}`];
	}
	const text = lines(cell.characters ?? "");
	return text === element.text ? [] : [`${element.id}: REST has ${JSON.stringify(text)}`];
}

function checkTable(element: Element<"table">, node: RestNode): string[] {
	const shape = grid(node);
	if (shape !== null && shape.rows === element.rows && shape.columns === element.columns) {
		return [];
	}
	const rest = shape === null ? "no cells it can place" : `${shape.rows} × ${shape.columns} cells`;
	return [`${element.id}: REST has ${rest}, the capture ${element.rows} × ${element.columns}`];
}

/** An end outside the capture is written as null, so REST may name any node there. */
function checkEnds(
	element: Element<"connector">,
	node: RestNode,
	ids: ReadonlySet<string>,
): string[] {
	const ends = [
		["start", element.from, node.connectorStart],
		["end", element.to, node.connectorEnd],
	] as const;
	return ends.flatMap(([end, captured, rest]) => {
		const expected = rest !== undefined && ids.has(rest) ? rest : null;
		return captured === expected
			? []
			: [
					`${element.id}: its ${end} is ${rest ?? "unattached"} in REST, ${captured ?? "null"} in the capture`,
				];
	});
}

function checkNode(
	element: Exclude<CapturedElement, Element<"cell">>,
	found: Placed,
	ids: ReadonlySet<string>,
): string[] {
	const { node, hidden } = found;
	const problems: string[] = [];
	if (hidden) {
		problems.push(`${element.id}: REST marks it hidden, and the capture has it`);
	}
	if (node.type !== KINDS[element.kind]) {
		problems.push(`${element.id}: a ${element.kind} in the capture is a ${node.type} in REST`);
	}
	switch (element.kind) {
		case "section": {
			return lines(node.name) === element.name
				? problems
				: [...problems, `${element.id}: REST names it ${JSON.stringify(node.name)}`];
		}
		case "table": {
			return [...problems, ...checkTable(element, node)];
		}
		case "connector": {
			problems.push(...checkEnds(element, node, ids));
			break;
		}
		case "sticky":
		case "shape":
		case "text": {
			break;
		}
	}
	const text = lines(node.characters ?? "");
	return text === element.text
		? problems
		: [...problems, `${element.id}: REST has the text ${JSON.stringify(text)}`];
}

function checkElement(
	element: CapturedElement,
	placed: ReadonlyMap<string, Placed>,
	ids: ReadonlySet<string>,
): string[] {
	if (element.kind === "cell") {
		return checkCell(element, placed);
	}
	const found = placed.get(element.id);
	return found === undefined
		? [`${element.id}: REST has no such node below the selection`]
		: checkNode(element, found, ids);
}

/**
 * Each disagreement between a recorded capture and the REST tree of the same selection. The capture must have every
 * shown node of a kind it reads, with REST's text, table size and connector ends, and nothing that REST marks hidden.
 * A recording leaves nothing out by choice, so a missing node is a disagreement.
 */
export function disagreements(
	recording: RecordedCapture,
	rest: ReadonlyMap<string, RestNode | null>,
): string[] {
	const roots = recording.roots.map((id) => rest.get(id) ?? null);
	const missing = recording.roots.filter((_, position) => roots[position] === null);
	if (missing.length > 0) {
		return missing.map((id) => `${id}: REST has no such node in the file`);
	}
	const placed = placeAll(roots.flatMap((root) => (root === null ? [] : [root])));
	const ids = new Set(recording.elements.map((element) => element.id));
	const problems = recording.elements.flatMap((element) => checkElement(element, placed, ids));
	for (const { node, hidden } of placed.values()) {
		if (!hidden && Object.values(KINDS).includes(node.type) && !ids.has(node.id)) {
			problems.push(`${node.id}: REST shows a ${node.type}, and the capture lacks it`);
		}
	}
	return problems;
}
