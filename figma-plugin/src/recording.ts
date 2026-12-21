/**
 * The format of a recording: what real FigJam gave the plugin for one fixture selection (`../test-fixtures`). The
 * recorder of the development builds writes it, the tests replay it through the fakes, and the REST oracle checks its
 * capture. `parseRecording` accepts exactly this format and refuses anything else, with the path of the first field
 * that does not match.
 */

import type { CapturedElement, LimitationCode, SelectionDocument } from "./capture.ts";

export const RECORDING_FORMAT = "hephaestus-figma-recording/1";

/** `figma.mixed` cannot pass through JSON, so a recording writes mixed fills as this string. */
export const MIXED = "MIXED";

export interface RecordedRect {
	readonly x: number;
	readonly y: number;
	readonly width: number;
	readonly height: number;
}

export type RecordedTransform = readonly [
	readonly [number, number, number],
	readonly [number, number, number],
];

export type RecordedEnd =
	| { readonly endpointNodeId: string }
	| { readonly position: { readonly x: number; readonly y: number } };

/** One table cell, as `cellAt` gave it on its own table. */
export interface RecordedCellSpec {
	readonly text: string;
	readonly width: number;
	readonly height: number;
}

/** A node and its subtree. A member that the node did not give, or whose read threw, is absent. */
export interface RecordedSpec {
	readonly id: string;
	readonly type: string;
	readonly name?: string;
	readonly visible?: boolean;
	readonly sectionContentsHidden?: boolean;
	/** TEXT: the node's own text. */
	readonly characters?: string;
	/** STICKY, SHAPE_WITH_TEXT and CONNECTOR: the text of its sublayer. */
	readonly text?: string;
	/** TABLE: each row's cells. */
	readonly cells?: readonly (readonly RecordedCellSpec[])[];
	readonly absoluteBoundingBox?: RecordedRect | null;
	readonly absoluteTransform?: RecordedTransform;
	readonly connectorStart?: RecordedEnd;
	readonly connectorEnd?: RecordedEnd;
	readonly fills?: readonly { readonly type: string }[] | typeof MIXED;
	readonly children?: readonly RecordedSpec[];
}

/** A selected table cell. It has no id of its own: it names its table and its place in it. */
export interface RecordedCell {
	readonly type: "TABLE_CELL";
	readonly parentId: string;
	readonly rowIndex: number;
	readonly columnIndex: number;
}

export type RecordedNode = RecordedSpec | RecordedCell;

/** What one node type gave: each probed member, and for a member read once, its value's type or Figma's error. */
export interface Surface {
	readonly members: readonly string[];
	readonly reads: Readonly<Record<string, string>>;
}

export interface Recording {
	readonly format: typeof RECORDING_FORMAT;
	/** The fixtures are FigJam boards. */
	readonly editorType: "figjam";
	readonly selection: readonly RecordedNode[];
	/** By node type: the members of the first node of that type in the selection. */
	readonly surfaces: Readonly<Record<string, Surface>>;
	/** Figma's message for each misuse that the fakes copy, as Figma threw it. */
	readonly errors: Readonly<Record<string, string>>;
	/** The plugin's capture of the selection, as it would send it. */
	readonly capture: SelectionDocument;
}

type Fields = Readonly<Record<string, unknown>>;

/** The fields of a JSON object. With `keys`, a field that is not one of them is refused. */
function fields(value: unknown, at: string, keys?: readonly string[]): Fields {
	if (typeof value !== "object" || value === null || Array.isArray(value)) {
		throw new Error(`${at}: not an object`);
	}
	const extra =
		keys === undefined ? undefined : Object.keys(value).find((key) => !keys.includes(key));
	if (extra !== undefined) {
		throw new Error(`${at}.${extra}: not part of the format`);
	}
	return Object.fromEntries(Object.entries(value));
}

function text(value: unknown, at: string): string {
	if (typeof value !== "string") {
		throw new Error(`${at}: not a string`);
	}
	return value;
}

function number(value: unknown, at: string): number {
	if (typeof value !== "number" || !Number.isFinite(value)) {
		throw new Error(`${at}: not a number`);
	}
	return value;
}

function index(value: unknown, at: string): number {
	const result = number(value, at);
	if (!Number.isInteger(result) || result < 0) {
		throw new Error(`${at}: not a count or an index`);
	}
	return result;
}

function flag(value: unknown, at: string): boolean {
	if (typeof value !== "boolean") {
		throw new Error(`${at}: not true or false`);
	}
	return value;
}

function textOrNull(value: unknown, at: string): string | null {
	return value === null ? null : text(value, at);
}

function list<T>(value: unknown, at: string, item: (entry: unknown, at: string) => T): T[] {
	if (!Array.isArray(value)) {
		throw new Error(`${at}: not a list`);
	}
	return value.map((entry: unknown, position) => item(entry, `${at}[${position}]`));
}

function optional<T>(
	value: unknown,
	at: string,
	item: (entry: unknown, at: string) => T,
): T | undefined {
	return value === undefined ? undefined : item(value, at);
}

function dictionary<T>(
	value: unknown,
	at: string,
	item: (entry: unknown, at: string) => T,
): Record<string, T> {
	const entries = Object.entries(fields(value, at));
	return Object.fromEntries(entries.map(([key, entry]) => [key, item(entry, `${at}.${key}`)]));
}

function rect(value: unknown, at: string): RecordedRect | null {
	if (value === null) {
		return null;
	}
	const f = fields(value, at, ["x", "y", "width", "height"]);
	return {
		x: number(f.x, `${at}.x`),
		y: number(f.y, `${at}.y`),
		width: number(f.width, `${at}.width`),
		height: number(f.height, `${at}.height`),
	};
}

function transform(value: unknown, at: string): RecordedTransform {
	const rows = list(value, at, (row, rowAt) => list(row, rowAt, number));
	const [first, second] = rows;
	if (rows.length !== 2 || first?.length !== 3 || second?.length !== 3) {
		throw new Error(`${at}: not a 2 × 3 matrix`);
	}
	return [
		[first[0] ?? 0, first[1] ?? 0, first[2] ?? 0],
		[second[0] ?? 0, second[1] ?? 0, second[2] ?? 0],
	];
}

function end(value: unknown, at: string): RecordedEnd {
	const f = fields(value, at, ["endpointNodeId", "position"]);
	if (f.endpointNodeId !== undefined) {
		return { endpointNodeId: text(f.endpointNodeId, `${at}.endpointNodeId`) };
	}
	const position = fields(f.position, `${at}.position`, ["x", "y"]);
	return {
		position: {
			x: number(position.x, `${at}.position.x`),
			y: number(position.y, `${at}.position.y`),
		},
	};
}

function cellSpec(value: unknown, at: string): RecordedCellSpec {
	const f = fields(value, at, ["text", "width", "height"]);
	return {
		text: text(f.text, `${at}.text`),
		width: number(f.width, `${at}.width`),
		height: number(f.height, `${at}.height`),
	};
}

function fills(value: unknown, at: string): RecordedSpec["fills"] {
	if (value === MIXED) {
		return MIXED;
	}
	return list(value, at, (paint, paintAt) => ({
		type: text(fields(paint, paintAt, ["type"]).type, `${paintAt}.type`),
	}));
}

const SPEC_KEYS = [
	"id",
	"type",
	"name",
	"visible",
	"sectionContentsHidden",
	"characters",
	"text",
	"cells",
	"absoluteBoundingBox",
	"absoluteTransform",
	"connectorStart",
	"connectorEnd",
	"fills",
	"children",
];

function spec(value: unknown, at: string): RecordedSpec {
	const f = fields(value, at, SPEC_KEYS);
	return {
		id: text(f.id, `${at}.id`),
		type: text(f.type, `${at}.type`),
		name: optional(f.name, `${at}.name`, text),
		visible: optional(f.visible, `${at}.visible`, flag),
		sectionContentsHidden: optional(f.sectionContentsHidden, `${at}.sectionContentsHidden`, flag),
		characters: optional(f.characters, `${at}.characters`, text),
		text: optional(f.text, `${at}.text`, text),
		cells: optional(f.cells, `${at}.cells`, (rows, rowsAt) =>
			list(rows, rowsAt, (row, rowAt) => list(row, rowAt, cellSpec)),
		),
		absoluteBoundingBox: optional(f.absoluteBoundingBox, `${at}.absoluteBoundingBox`, rect),
		absoluteTransform: optional(f.absoluteTransform, `${at}.absoluteTransform`, transform),
		connectorStart: optional(f.connectorStart, `${at}.connectorStart`, end),
		connectorEnd: optional(f.connectorEnd, `${at}.connectorEnd`, end),
		fills: optional(f.fills, `${at}.fills`, fills),
		children: optional(f.children, `${at}.children`, (children, childrenAt) =>
			list(children, childrenAt, spec),
		),
	};
}

function recordedNode(value: unknown, at: string): RecordedNode {
	if (fields(value, at).type !== "TABLE_CELL") {
		return spec(value, at);
	}
	const f = fields(value, at, ["type", "parentId", "rowIndex", "columnIndex"]);
	return {
		type: "TABLE_CELL",
		parentId: text(f.parentId, `${at}.parentId`),
		rowIndex: index(f.rowIndex, `${at}.rowIndex`),
		columnIndex: index(f.columnIndex, `${at}.columnIndex`),
	};
}

function surface(value: unknown, at: string): Surface {
	const f = fields(value, at, ["members", "reads"]);
	return {
		members: list(f.members, `${at}.members`, text),
		reads: dictionary(f.reads, `${at}.reads`, text),
	};
}

function element(value: unknown, at: string): CapturedElement {
	const { kind } = fields(value, at);
	switch (kind) {
		case "section": {
			const f = fields(value, at, ["id", "kind", "parent", "name"]);
			return {
				id: text(f.id, `${at}.id`),
				kind,
				parent: textOrNull(f.parent, `${at}.parent`),
				name: text(f.name, `${at}.name`),
			};
		}
		case "table": {
			const f = fields(value, at, [
				"id",
				"kind",
				"parent",
				"rows",
				"columns",
				"headerRow",
				"headerColumn",
			]);
			return {
				id: text(f.id, `${at}.id`),
				kind,
				parent: textOrNull(f.parent, `${at}.parent`),
				rows: index(f.rows, `${at}.rows`),
				columns: index(f.columns, `${at}.columns`),
				headerRow: flag(f.headerRow, `${at}.headerRow`),
				headerColumn: flag(f.headerColumn, `${at}.headerColumn`),
			};
		}
		case "cell": {
			const f = fields(value, at, ["id", "kind", "parent", "row", "column", "text"]);
			return {
				id: text(f.id, `${at}.id`),
				kind,
				parent: text(f.parent, `${at}.parent`),
				row: index(f.row, `${at}.row`),
				column: index(f.column, `${at}.column`),
				text: text(f.text, `${at}.text`),
			};
		}
		case "sticky":
		case "shape":
		case "text": {
			const f = fields(value, at, ["id", "kind", "parent", "text", "cell", "tables"]);
			return {
				id: text(f.id, `${at}.id`),
				kind,
				parent: textOrNull(f.parent, `${at}.parent`),
				text: text(f.text, `${at}.text`),
				cell: optional(f.cell, `${at}.cell`, text),
				tables: optional(f.tables, `${at}.tables`, (entries, entriesAt) =>
					list(entries, entriesAt, text),
				),
			};
		}
		case "connector": {
			const f = fields(value, at, ["id", "kind", "parent", "text", "from", "to", "freeEnds"]);
			return {
				id: text(f.id, `${at}.id`),
				kind,
				parent: textOrNull(f.parent, `${at}.parent`),
				text: text(f.text, `${at}.text`),
				from: textOrNull(f.from, `${at}.from`),
				to: textOrNull(f.to, `${at}.to`),
				freeEnds: optional(f.freeEnds, `${at}.freeEnds`, (entries, entriesAt) =>
					list(entries, entriesAt, (entry, entryAt) => {
						if (entry !== "from" && entry !== "to") {
							throw new Error(`${entryAt}: not a connector end`);
						}
						return entry;
					}),
				),
			};
		}
		default: {
			throw new Error(`${at}.kind: not a kind that the capture writes`);
		}
	}
}

/** Every code, so that the compiler reports a code that the capture adds and this list lacks. */
const LIMITATIONS: Readonly<Record<LimitationCode, true>> = {
	HIDDEN: true,
	EXCLUDED: true,
	IMAGE: true,
	MEDIA: true,
	EMBED: true,
	WIDGET: true,
	DRAWING: true,
	STAMP: true,
	NOT_PLACED: true,
	NOT_CAPTURED: true,
};

function isLimitation(value: unknown): value is LimitationCode {
	return typeof value === "string" && Object.hasOwn(LIMITATIONS, value);
}

function limitation(value: unknown, at: string): SelectionDocument["limitations"][number] {
	const f = fields(value, at, ["code", "count", "nodeTypes"]);
	if (!isLimitation(f.code)) {
		throw new Error(`${at}.code: not a limitation code`);
	}
	return {
		code: f.code,
		count: index(f.count, `${at}.count`),
		nodeTypes: dictionary(f.nodeTypes, `${at}.nodeTypes`, index),
	};
}

function capture(value: unknown, at: string): SelectionDocument {
	const f = fields(value, at, ["normalizer", "elements", "limitations"]);
	if (f.normalizer !== "figma-selection/1") {
		throw new Error(`${at}.normalizer: not figma-selection/1`);
	}
	return {
		normalizer: f.normalizer,
		elements: list(f.elements, `${at}.elements`, element),
		limitations: list(f.limitations, `${at}.limitations`, limitation),
	};
}

/** A recording read from JSON, or an error that names the first field that does not match the format. */
export function parseRecording(value: unknown, at = "recording"): Recording {
	const f = fields(value, at, [
		"format",
		"editorType",
		"selection",
		"surfaces",
		"errors",
		"capture",
	]);
	if (f.format !== RECORDING_FORMAT) {
		throw new Error(`${at}.format: not ${RECORDING_FORMAT}`);
	}
	if (f.editorType !== "figjam") {
		throw new Error(`${at}.editorType: not figjam`);
	}
	const selection = list(f.selection, `${at}.selection`, recordedNode);
	if (selection.length === 0) {
		throw new Error(`${at}.selection: empty`);
	}
	return {
		format: f.format,
		editorType: f.editorType,
		selection,
		surfaces: dictionary(f.surfaces, `${at}.surfaces`, surface),
		errors: dictionary(f.errors, `${at}.errors`, text),
		capture: capture(f.capture, `${at}.capture`),
	};
}
