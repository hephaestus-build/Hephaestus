/**
 * The FigJam capture: a selection becomes the `figma-selection/1` document. The member previews exactly this document,
 * and Hephaestus stores exactly these bytes (CONTRACT § 3, `normalized_by: CLIENT`). The server indexes it into citable
 * elements itself and never accepts an index that a client made.
 *
 * Only the selected nodes and their children are read. Colour, authors, comments, plugin data and the file are never
 * read. A note's position comes from structure only: a sticky over a table stays a sticky, and no cell is guessed for it.
 */

/** A connector end is attached to a node, or only placed on the canvas. */
type ConnectorEnd =
	| { readonly endpointNodeId: string }
	| { readonly position: { readonly x: number; readonly y: number } };

function attachedTo(end: ConnectorEnd | undefined): string | undefined {
	return end !== undefined && "endpointNodeId" in end ? end.endpointNodeId : undefined;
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
	readonly cellAt?: (
		row: number,
		column: number,
	) => { readonly text: { readonly characters: string } };
	readonly connectorStart?: ConnectorEnd;
	readonly connectorEnd?: ConnectorEnd;
}

export type CapturedElement =
	| { id: string; kind: "section"; parent: string | null; name: string }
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
	| { id: string; kind: "sticky" | "shape" | "text"; parent: string | null; text: string }
	| {
			id: string;
			kind: "connector";
			parent: string | null;
			text: string;
			from: string | null;
			to: string | null;
	  };

/** What the capture left out, by reason. A review cannot claim that anything is absent while one of these is counted. */
const LIMITATION_CODES = ["HIDDEN", "EXCLUDED", "NOT_CAPTURED"] as const;
export type LimitationCode = (typeof LIMITATION_CODES)[number];

export interface SelectionDocument {
	normalizer: "figma-selection/1";
	elements: CapturedElement[];
	limitations: { code: LimitationCode; count: number }[];
}

export interface CaptureChoices {
	/** Element ids the member left out in the preview. Everything below them is left out too. */
	readonly excluded?: ReadonlySet<string>;
	/** Tables whose first row or first column the member confirmed as headers. Nothing is assumed otherwise. */
	readonly headers?: ReadonlyMap<string, { readonly row: boolean; readonly column: boolean }>;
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

type Counts = Record<LimitationCode, number>;

/** A table and each of its cells, row by row. A cell the member left out is counted, not written. */
function tableElements(
	node: CaptureNode,
	parent: string | null,
	choices: CaptureChoices,
	counts: Counts,
): CapturedElement[] {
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
				counts.EXCLUDED += 1;
				continue;
			}
			const text = normalizeText(node.cellAt?.(row, column).text.characters ?? "");
			elements.push({ id, kind: "cell", parent: node.id, row, column, text });
		}
	}
	return elements;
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
				parent,
				text: normalizeText(node.text?.characters ?? ""),
			};
		}
		case "TEXT": {
			return { id: node.id, kind: "text", parent, text: normalizeText(node.characters ?? "") };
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
	const ends = new Map<string, { from: string | undefined; to: string | undefined }>();
	const counts: Counts = { HIDDEN: 0, EXCLUDED: 0, NOT_CAPTURED: 0 };

	const visit = (node: CaptureNode, parent: string | null) => {
		if (node.visible === false) {
			counts.HIDDEN += 1;
			return;
		}
		if (choices.excluded?.has(node.id) === true) {
			counts.EXCLUDED += 1;
			return;
		}
		if (node.type === "SECTION" || node.type === "GROUP") {
			// A group only gathers nodes: it adds no element, and its children keep the group's parent.
			const childParent = node.type === "SECTION" ? node.id : parent;
			if (node.type === "SECTION") {
				elements.push({
					id: node.id,
					kind: "section",
					parent,
					name: normalizeText(node.name ?? ""),
				});
			}
			if (node.sectionContentsHidden === true) {
				counts.HIDDEN += node.children?.length ?? 0;
				return;
			}
			for (const child of node.children ?? []) {
				visit(child, childParent);
			}
			return;
		}
		if (node.type === "TABLE") {
			elements.push(...tableElements(node, parent, choices, counts));
			return;
		}
		const element = leafElement(node, parent);
		if (element === undefined) {
			// Images, media, embeds, stamps, widgets and drawings yield no element, and nothing below them is read.
			counts.NOT_CAPTURED += 1;
			return;
		}
		elements.push(element);
		if (element.kind === "connector") {
			ends.set(element.id, {
				from: attachedTo(node.connectorStart),
				to: attachedTo(node.connectorEnd),
			});
		}
	};
	for (const node of selection) {
		visit(node, null);
	}

	// A connector end names another element only when that element is in this document. An end outside the selection,
	// left out, or attached to nothing is recorded without content.
	const ids = new Set(elements.map((element) => element.id));
	const inDocument = (id: string | undefined) => (id !== undefined && ids.has(id) ? id : null);
	for (const element of elements) {
		const end = ends.get(element.id);
		if (element.kind === "connector" && end !== undefined) {
			element.from = inDocument(end.from);
			element.to = inDocument(end.to);
		}
	}

	const limitations = LIMITATION_CODES.filter((code) => counts[code] > 0).map((code) => ({
		code,
		count: counts[code],
	}));
	return { normalizer: "figma-selection/1", elements, limitations };
}
