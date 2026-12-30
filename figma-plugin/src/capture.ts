/**
 * The FigJam capture: a selection becomes the `figma-selection/1` document. The member previews exactly this document,
 * and Hephaestus stores exactly these bytes (CONTRACT § 3, `normalized_by: CLIENT`). The server indexes it into citable
 * elements itself and never accepts an index that a client made.
 *
 * The preview includes bounds, a solid sticky fill and the author label that the board shows. The capture never
 * reads a hidden author, comments, plugin data or the file. A note names a table cell only if its centre identifies
 * exactly one cell. A note over a table with no unique cell counts as NOT_PLACED.
 */

interface Box {
	readonly x: number;
	readonly y: number;
	readonly width: number;
	readonly height: number;
}

/** A 2 × 3 affine matrix, as Figma gives it. */
type Matrix = readonly [readonly [number, number, number], readonly [number, number, number]];

/** A connector end is attached to a node, or only placed on the canvas. */
type ConnectorEnd =
	| { readonly endpointNodeId: string }
	| { readonly position: { readonly x: number; readonly y: number } };

function attachedTo(end: ConnectorEnd | undefined): string | undefined {
	return end !== undefined && "endpointNodeId" in end ? end.endpointNodeId : undefined;
}

/** An end placed on the canvas and attached to no node. An end that Figma did not give is not known to be free. */
function free(end: ConnectorEnd | undefined): boolean {
	return end !== undefined && !("endpointNodeId" in end);
}

/** The nodes that a connector's ends name, and which of its ends are attached to nothing. */
function connectorEnds(node: CaptureNode) {
	const freeEnds: ("from" | "to")[] = [];
	if (free(node.connectorStart)) {
		freeEnds.push("from");
	}
	if (free(node.connectorEnd)) {
		freeEnds.push("to");
	}
	return {
		from: attachedTo(node.connectorStart),
		to: attachedTo(node.connectorEnd),
		free: freeEnds,
	};
}

/** The node fields the capture reads. Nothing else of a node is read. */
export interface CaptureNode {
	readonly id: string;
	readonly type: string;
	readonly visible?: boolean;
	/** FigJam's "Hide section": the section shows, its contents do not, and each child keeps its own `visible`. */
	readonly sectionContentsHidden?: boolean;
	readonly name?: string;
	readonly children?: readonly CaptureNode[];
	/** A text node's own text. */
	readonly characters?: string;
	/** The text sublayer of a sticky, a shape with text, or a connector label. */
	readonly text?: { readonly characters: string };
	readonly numRows?: number;
	readonly numColumns?: number;
	/**
	 * A method of the Figma node. Figma throws "Expected node, got undefined" on a call without the node as `this`,
	 * so the type refuses a call on a detached `cellAt`.
	 */
	readonly cellAt?: (
		this: CaptureNode,
		row: number,
		column: number,
	) => {
		readonly text: { readonly characters: string };
		readonly width?: number;
		readonly height?: number;
	};
	/** Bounds of the selected node in canvas coordinates. */
	readonly absoluteBoundingBox?: Box | null;
	/**
	 * Where the node sits on the canvas, with the turns of its parents. A table node has no `rotation`.
	 * A turned table's bounding box does not show where its cells are, so nothing is placed on it.
	 */
	readonly absoluteTransform?: Matrix;
	readonly connectorStart?: ConnectorEnd;
	readonly connectorEnd?: ConnectorEnd;
	readonly authorVisible?: boolean;
	readonly authorName?: string;
	readonly fills?:
		| readonly {
				readonly type: string;
				readonly visible?: boolean;
				readonly color?: { readonly r: number; readonly g: number; readonly b: number };
		  }[]
		| symbol;
}

export type CapturedElement =
	| { id: string; kind: "section"; parent: string | null; name: string; bounds?: Box }
	| {
			id: string;
			kind: "table";
			parent: string | null;
			rows: number;
			columns: number;
			headerRow: boolean;
			headerColumn: boolean;
	  }
	| { id: string; kind: "cell"; parent: string; row: number; column: number; text: string }
	| {
			id: string;
			kind: "sticky" | "shape" | "text";
			bounds?: Box;
			displayedAuthor?: string;
			color?: string;
			parent: string | null;
			text: string;
			/** The table cell under the note's centre. Written only when one cell holds it. */
			cell?: string;
			/**
			 * The captured tables that the note lies over without a cell: its centre is on an edge, or the capture cannot
			 * place notes on the table. Written only for such a note, which the `NOT_PLACED` limitation counts.
			 */
			tables?: string[];
	  }
	| {
			id: string;
			kind: "connector";
			parent: string | null;
			text: string;
			from: string | null;
			to: string | null;
			/**
			 * The null ends that are attached to nothing. A null end that this list does not name is attached to a node
			 * outside the document. Written only when an end is free.
			 */
			freeEnds?: ("from" | "to")[];
	  };

/**
 * What the capture left out, by reason or by the kind of node it does not read. A stamp holds no text and no relation,
 * so Hephaestus does not count it. A note that lies over a table in no one cell is `NOT_PLACED`: its text is sent, but
 * not the row and column that it belongs to.
 */
const LIMITATION_CODES = [
	"HIDDEN",
	"EXCLUDED",
	"IMAGE",
	"MEDIA",
	"EMBED",
	"WIDGET",
	"DRAWING",
	"STAMP",
	"NOT_PLACED",
	"NOT_CAPTURED",
] as const;
type LimitationCode = (typeof LIMITATION_CODES)[number];

export interface SelectionDocument {
	normalizer: "figma-selection/1";
	elements: CapturedElement[];
	limitations: { code: LimitationCode; count: number; nodeTypes: Record<string, number> }[];
}

export interface CaptureChoices {
	/** Element ids the member left out in the preview. Everything below them is left out too. */
	readonly excluded?: ReadonlySet<string>;
	/**
	 * The member's choice of header row and column per table. A table without a choice starts with the headers that it
	 * looks like it has (`looksLikeHeaders`), and the preview shows them ticked.
	 */
	readonly headers?: ReadonlyMap<string, { readonly row: boolean; readonly column: boolean }>;
}

/** Nodes that hold other nodes. A section is an element; a group or a frame only gathers its children. */
const GATHERING: ReadonlySet<string> = new Set(["SECTION", "GROUP", "FRAME"]);

/** The nodes that `leafElement` turns into one element each. Every other leaf is left out and counted. */
const LEAVES: ReadonlySet<string> = new Set(["CONNECTOR", "STICKY", "SHAPE_WITH_TEXT", "TEXT"]);

/**
 * How the capture reads a node, so that the selection summary counts what the capture sends: `gathers` reads the
 * children (a section is also an element of its own), `table` is the table and its cells, `element` is one element,
 * and `left-out` yields none and is not read below. A table without `cellAt` gives no cell text, so it is left out
 * and counted, not sent with empty cells.
 */
export function readAs(node: {
	readonly type: string;
	readonly cellAt?: unknown;
}): "gathers" | "table" | "element" | "left-out" {
	if (GATHERING.has(node.type)) {
		return "gathers";
	}
	if (node.type === "TABLE") {
		return typeof node.cellAt === "function" ? "table" : "left-out";
	}
	return LEAVES.has(node.type) ? "element" : "left-out";
}

const TEXT_KINDS = { STICKY: "sticky", SHAPE_WITH_TEXT: "shape", TEXT: "text" } as const;

/** One cell's id: a table cell has no node id of its own (PLUGIN-DESIGN § 3). */
export function cellId(tableId: string, row: number, column: number): string {
	return `${tableId}/${row}/${column}`;
}

/** With the `u` flag a lone half of a surrogate pair is its own code point, and a whole pair is never in this range. */
const LONE_SURROGATE = /^[\uD800-\uDFFF]$/u;

/**
 * The same text on every platform, read the way the server's `FigmaText` reads it: any line break becomes `\n`, and a
 * line break means a new citable line. A lone half of a surrogate pair is no character, so it becomes U+FFFD.
 */
function normalizeText(value: string): string {
	// Split and join, because the main thread targets ES2017, which has no `replaceAll` or `toWellFormed`.
	// Every break that Java's `\R` matches, so the server's indexer splits the same lines.
	const joined = value.split(/\r\n|[\n\v\f\r\u0085\u2028\u2029]/u).join("\n");
	let wellFormed = "";
	// `for…of` walks code points: a pair arrives whole, a lone half alone.
	for (const point of joined) {
		wellFormed += LONE_SURROGATE.test(point) ? "\uFFFD" : point;
	}
	return wellFormed;
}

type Counts = Partial<Record<LimitationCode, Record<string, number>>>;

/** Only type tokens and counts enter a limitation. Never include a node's name, text or id. */
function omit(counts: Counts, code: LimitationCode, type: string) {
	counts[code] ??= {};
	const nodeTypes = counts[code];
	const key = /^[A-Z][A-Z0-9_]{0,63}$/u.test(type) ? type : "UNKNOWN";
	nodeTypes[key] = (nodeTypes[key] ?? 0) + 1;
}

/** FigJam's drawn and vector nodes: marker strokes, lines, washi tape and plain shapes. */
const DRAWN = new Set([
	"HIGHLIGHT",
	"VECTOR",
	"LINE",
	"WASHI_TAPE",
	"RECTANGLE",
	"ELLIPSE",
	"POLYGON",
	"STAR",
	"BOOLEAN_OPERATION",
]);

/** Why a node that yields no element is left out: its kind, or NOT_CAPTURED for a kind the capture does not know. */
function leftOutAs(node: CaptureNode): LimitationCode {
	const { fills } = node;
	if (typeof fills !== "symbol" && fills?.some((paint) => paint.type === "IMAGE") === true) {
		return "IMAGE";
	}
	switch (node.type) {
		case "MEDIA": {
			return "MEDIA";
		}
		case "EMBED":
		case "LINK_UNFURL": {
			return "EMBED";
		}
		case "WIDGET": {
			return "WIDGET";
		}
		case "STAMP": {
			return "STAMP";
		}
		default: {
			return DRAWN.has(node.type) ? "DRAWING" : "NOT_CAPTURED";
		}
	}
}

/**
 * How far from a cell's edge a note's centre must lie, in canvas units. A centre on or near an edge is between two
 * cells, and the note names neither.
 */
const EDGE_MARGIN = 2;

/** A captured table's cell edges on the canvas: columns from the widths of row 1, rows from the heights of column 1. */
interface Grid {
	readonly table: string;
	readonly columns: readonly number[];
	readonly rows: readonly number[];
}

/** Each edge from the first, or null when a size is missing: a table with an unsized cell places no note. */
function edges(start: number, sizes: readonly (number | undefined)[]): number[] | null {
	const result = [start];
	let at = start;
	for (const size of sizes) {
		if (size === undefined || !(size > 0)) {
			return null;
		}
		at += size;
		result.push(at);
	}
	return result;
}

/** True when the transform neither turns nor mirrors the node. A full turn leaves float noise, hence the tolerance. */
function upright(transform: Matrix | undefined): boolean {
	if (transform === undefined) {
		return true;
	}
	const [[xx, xy], [yx, yy]] = transform;
	return xx > 0 && yy > 0 && Math.abs(xy) < 1e-6 && Math.abs(yx) < 1e-6;
}

function gridOf(node: CaptureNode): Grid | null {
	const { absoluteBoundingBox: box } = node;
	const rows = node.numRows ?? 0;
	const columns = node.numColumns ?? 0;
	if (
		box === undefined ||
		box === null ||
		node.cellAt === undefined ||
		rows === 0 ||
		columns === 0 ||
		!upright(node.absoluteTransform)
	) {
		return null;
	}
	const columnEdges = edges(
		box.x,
		Array.from({ length: columns }, (_, column) => node.cellAt?.(0, column).width),
	);
	const rowEdges = edges(
		box.y,
		Array.from({ length: rows }, (_, row) => node.cellAt?.(row, 0).height),
	);
	return columnEdges && rowEdges ? { table: node.id, columns: columnEdges, rows: rowEdges } : null;
}

/** True when the two boxes share an area. Touching edges share none. */
function overlaps(a: Box, b: Box): boolean {
	return a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height;
}

/** The band that holds a coordinate clear of both its edges, or -1. */
function band(bounds: readonly number[], at: number): number {
	return bounds.findIndex(
		(start, index) =>
			index + 1 < bounds.length &&
			at > start + EDGE_MARGIN &&
			at < (bounds[index + 1] ?? start) - EDGE_MARGIN,
	);
}

/** The one captured cell under a note's centre, or undefined when none or more than one table holds it. */
function cellUnder(box: Box, grids: readonly Grid[], ids: ReadonlySet<string>): string | undefined {
	const x = box.x + box.width / 2;
	const y = box.y + box.height / 2;
	const found = grids.flatMap((grid) => {
		const column = band(grid.columns, x);
		const row = band(grid.rows, y);
		return column < 0 || row < 0 ? [] : [cellId(grid.table, row, column)];
	});
	const [only] = found;
	return found.length === 1 && only !== undefined && ids.has(only) ? only : undefined;
}

/** A header holds one short line: a phase or a row's name, not an entry. */
const HEADER_LENGTH = 60;

/**
 * Whether the first row (or column) of a table reads as headers: every cell in it, the corner aside, holds one short
 * line, and no note sits on any of them. A row that the member left out in part is not assumed to be headers.
 */
function looksLikeHeaders(
	table: { id: string; rows: number; columns: number },
	along: "row" | "column",
	texts: ReadonlyMap<string, string>,
	placedOn: ReadonlySet<string>,
): boolean {
	const count = along === "row" ? table.columns : table.rows;
	if (table.rows < 2 || table.columns < 2) {
		return false;
	}
	for (let index = 1; index < count; index += 1) {
		const id = along === "row" ? cellId(table.id, 0, index) : cellId(table.id, index, 0);
		const text = texts.get(id)?.trim();
		if (
			text === undefined ||
			text === "" ||
			text.includes("\n") ||
			text.length > HEADER_LENGTH ||
			placedOn.has(id)
		) {
			return false;
		}
	}
	return true;
}

/** A table and each of its cells, row by row, and how many cells the member left out: those are not written. */
function tableElements(
	node: CaptureNode,
	parent: string | null,
	choices: CaptureChoices,
): { elements: CapturedElement[]; excluded: number } {
	let excluded = 0;
	const rows = node.numRows ?? 0;
	const columns = node.numColumns ?? 0;
	const headers = choices.headers?.get(node.id);
	const elements: CapturedElement[] = [
		{
			id: node.id,
			kind: "table",
			parent,
			rows,
			columns,
			headerRow: headers?.row ?? false,
			headerColumn: headers?.column ?? false,
		},
	];
	for (let row = 0; row < rows; row += 1) {
		for (let column = 0; column < columns; column += 1) {
			const id = cellId(node.id, row, column);
			if (choices.excluded?.has(id) === true) {
				excluded += 1;
				continue;
			}
			const text = normalizeText(node.cellAt?.(row, column).text.characters ?? "");
			elements.push({ id, kind: "cell", parent: node.id, row, column, text });
		}
	}
	return { elements, excluded };
}

function boundsOf(node: CaptureNode): { bounds?: Box } {
	const box = node.absoluteBoundingBox;
	if (!box) {
		return {};
	}
	const { x, y, width, height } = box;
	if (
		![x, y, width, height].every((value) => Number.isFinite(value) && Math.abs(value) <= 1e9) ||
		width < 0 ||
		height < 0
	) {
		return {};
	}
	return { bounds: { x, y, width, height } };
}

function stickyDetails(node: CaptureNode): { displayedAuthor?: string; color?: string } {
	const name = node.authorVisible === true ? node.authorName?.trim() : undefined;
	const displayedAuthor =
		name !== undefined && name !== "" && name.length <= 256 && !/\p{Cc}/u.test(name)
			? name
			: undefined;
	const { fills } = node;
	const fill =
		typeof fills === "symbol" ? undefined : fills?.find((paint) => paint.visible !== false);
	const rgb = fill?.type === "SOLID" ? fill.color : undefined;
	const channels = rgb ? [rgb.r, rgb.g, rgb.b] : [];
	const color =
		channels.length === 3 && channels.every((value) => value >= 0 && value <= 1)
			? `#${channels
					.map((value) =>
						Math.round(value * 255)
							.toString(16)
							.padStart(2, "0"),
					)
					.join("")
					.toUpperCase()}`
			: undefined;
	return {
		...(displayedAuthor === undefined ? {} : { displayedAuthor }),
		...(color === undefined ? {} : { color }),
	};
}

/** A node with text and no children the capture reads, or nothing for a node it does not capture. */
function leafElement(node: CaptureNode, parent: string | null): CapturedElement | undefined {
	switch (node.type) {
		case "CONNECTOR": {
			// Its ends are resolved once the whole selection is read.
			return {
				id: node.id,
				kind: "connector",
				parent,
				text: normalizeText(node.text?.characters ?? ""),
				from: null,
				to: null,
			};
		}
		case "STICKY":
		case "SHAPE_WITH_TEXT": {
			return {
				id: node.id,
				kind: TEXT_KINDS[node.type],
				...boundsOf(node),
				...(node.type === "STICKY" ? stickyDetails(node) : {}),
				parent,
				text: normalizeText(node.text?.characters ?? ""),
			};
		}
		case "TEXT": {
			return {
				id: node.id,
				kind: "text",
				parent,
				...boundsOf(node),
				text: normalizeText(node.characters ?? ""),
			};
		}
		default: {
			return undefined;
		}
	}
}

export function captureSelection(
	selection: readonly CaptureNode[],
	choices: CaptureChoices = {},
): SelectionDocument {
	const elements: CapturedElement[] = [];
	const ends = new Map<
		string,
		{ from: string | undefined; to: string | undefined; free: ("from" | "to")[] }
	>();
	const grids: Grid[] = [];
	// Every captured table with a box, also one whose cells the capture cannot place notes on.
	const tables: { readonly id: string; readonly box: Box }[] = [];
	const boxes = new Map<string, Box>();
	const types = new Map<string, string>();
	const counts: Counts = {};

	// A node that Figma cannot give the capture is left out and counted, and the rest of the selection is still read.
	// Each kind of node adds its elements only after every read of it has worked.
	const visit = (node: CaptureNode, parent: string | null) => {
		try {
			read(node, parent);
		} catch {
			omit(counts, "NOT_CAPTURED", node.type);
		}
	};
	const readTable = (node: CaptureNode, parent: string | null) => {
		const table = tableElements(node, parent, choices);
		const grid = gridOf(node);
		elements.push(...table.elements);
		for (let cell = 0; cell < table.excluded; cell += 1) {
			omit(counts, "EXCLUDED", "TABLE_CELL");
		}
		if (grid !== null) {
			grids.push(grid);
		}
		if (node.absoluteBoundingBox) {
			tables.push({ id: node.id, box: node.absoluteBoundingBox });
		}
	};
	const read = (node: CaptureNode, parent: string | null) => {
		if (node.visible === false) {
			omit(counts, "HIDDEN", node.type);
			return;
		}
		if (choices.excluded?.has(node.id) === true) {
			omit(counts, "EXCLUDED", node.type);
			return;
		}
		const how = readAs(node);
		if (how === "gathers") {
			// A group or a frame only gathers nodes: it adds no element, and its children keep its parent.
			const childParent = node.type === "SECTION" ? node.id : parent;
			if (node.type === "SECTION") {
				elements.push({
					id: node.id,
					kind: "section",
					...boundsOf(node),
					parent,
					name: normalizeText(node.name ?? ""),
				});
			}
			if (node.sectionContentsHidden === true) {
				for (const child of node.children ?? []) {
					omit(counts, "HIDDEN", child.type);
				}
				return;
			}
			for (const child of node.children ?? []) {
				visit(child, childParent);
			}
			return;
		}
		if (how === "table") {
			readTable(node, parent);
			return;
		}
		const element = how === "element" ? leafElement(node, parent) : undefined;
		if (element === undefined) {
			// Images, media, embeds, stamps, widgets and drawings yield no element, and nothing below them is read.
			omit(counts, leftOutAs(node), node.type);
			return;
		}
		const box = node.absoluteBoundingBox;
		const end = element.kind === "connector" ? connectorEnds(node) : undefined;
		elements.push(element);
		types.set(element.id, node.type);
		if (box) {
			boxes.set(element.id, box);
		}
		if (end !== undefined) {
			ends.set(element.id, end);
		}
	};
	for (const node of selection) {
		visit(node, null);
	}

	// A connector end names another element only when that element is in this document. An end outside the selection,
	// left out, or attached to nothing is recorded without content, and an end attached to nothing is named free.
	const ids = new Set(elements.map((element) => element.id));
	const inDocument = (id: string | undefined) => (id !== undefined && ids.has(id) ? id : null);
	for (const element of elements) {
		const end = ends.get(element.id);
		if (element.kind === "connector" && end !== undefined) {
			element.from = inDocument(end.from);
			element.to = inDocument(end.to);
			if (end.free.length > 0) {
				element.freeEnds = end.free;
			}
		}
		const box = boxes.get(element.id);
		if ((element.kind === "sticky" || element.kind === "shape" || element.kind === "text") && box) {
			const cell = cellUnder(box, grids, ids);
			if (cell !== undefined) {
				element.cell = cell;
				continue;
			}
			// A note over a table that names no cell is counted, so that a review does not read the cell under it as
			// empty. A note off every table is in no grid, and nothing is missing.
			const over = tables.filter((table) => overlaps(box, table.box)).map((table) => table.id);
			if (over.length > 0) {
				element.tables = over;
				omit(counts, "NOT_PLACED", types.get(element.id) ?? "UNKNOWN");
			}
		}
	}

	// Headers the member did not choose are read from the table itself, once every note is placed.
	const texts = new Map(
		elements.flatMap((element) => (element.kind === "cell" ? [[element.id, element.text]] : [])),
	);
	const placedOn = new Set(
		elements.flatMap((element) =>
			"cell" in element && element.cell !== undefined ? [element.cell] : [],
		),
	);
	for (const element of elements) {
		if (element.kind === "table" && choices.headers?.has(element.id) !== true) {
			element.headerRow = looksLikeHeaders(element, "row", texts, placedOn);
			element.headerColumn = looksLikeHeaders(element, "column", texts, placedOn);
		}
	}

	const limitations = LIMITATION_CODES.flatMap((code) => {
		const nodeTypes = counts[code];
		if (!nodeTypes) {
			return [];
		}
		const count = Object.values(nodeTypes).reduce((sum, value) => sum + value, 0);
		return [{ code, count, nodeTypes }];
	});
	return { normalizer: "figma-selection/1", elements, limitations };
}
