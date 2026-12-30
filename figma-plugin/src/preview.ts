import type { CapturedElement, SelectionDocument } from "./capture.ts";
import { ELEMENT_LIMIT } from "./selection-summary.ts";

/** The January limit on one snapshot (CONTRACT § 3). */
export const DOCUMENT_BYTE_LIMIT = 2 * 1024 * 1024;

export interface PreviewRow {
	id: string;
	/** How many captured parents the element has, for indentation. */
	depth: number;
	text: string;
	/** Whether the element is in the document that would be sent. */
	included: boolean;
	/** Whether a parent is left out, so this element is left out with it. */
	locked: boolean;
	/** A table's header choices: those Hephaestus detected, as the member left or changed them. */
	headers?: { row: boolean; column: boolean };
}

export interface Preview {
	rows: PreviewRow[];
	/** What the capture left out, in words. */
	notes: string[];
	/** Whether the document is over the size Hephaestus accepts. */
	tooLarge: boolean;
}

/** The preview's line when a selected table cell was read as its whole table. */
export const WHOLE_TABLE_NOTE = "You selected a table cell, so Hephaestus reads its whole table.";

function count(value: number, one: string, many: string): string {
	return value === 1 ? `1 ${one}` : `${value.toLocaleString("en")} ${many}`;
}

export function selectionLabel({ elements }: SelectionDocument) {
	const sections = elements.filter((e) => e.kind === "section");
	const tables = elements.filter((e) => e.kind === "table");
	const notes = elements.filter((e) => e.kind === "sticky").length;
	const parts = [];
	const name = sections[0]?.name.trim() ?? "";
	if (sections.length === 1 && name !== "") {
		parts.push(name);
	}
	// A table's whole grid, headers included, as the board shows it.
	const [table] = tables;
	if (tables.length === 1 && table !== undefined) {
		parts.push(
			`Table, ${count(table.rows, "row", "rows")} × ${count(table.columns, "column", "columns")}`,
		);
	} else if (tables.length > 1) {
		parts.push(count(tables.length, "table", "tables"));
	}
	if (notes > 0) {
		parts.push(count(notes, "note", "notes"));
	}
	if (parts.length > 0) {
		return parts.join(" · ");
	}
	return elements.length === 0 ? "No items included" : count(elements.length, "item", "items");
}

function shown(text: string): string {
	return text === "" ? "(empty)" : text;
}

/**
 * The code points of a text, as the server's indexer counts them (`offsetByCodePoints`), so a long name is cut where
 * the server cuts it and a character such as an emoji stays whole. `for…of` walks code points.
 */
function codePoints(text: string): string[] {
	const points: string[] = [];
	for (const point of text) {
		points.push(point);
	}
	return points;
}

/** A connector end, named by its element's first line. */
function endName(element: CapturedElement | undefined): string {
	if (element === undefined) {
		// Outside the selection, left out, or attached to no node: the document holds nothing there.
		return "nothing in the selection";
	}
	let words = "";
	if (element.kind === "section") {
		words = element.name;
	} else if ("text" in element) {
		words = element.text;
	}
	const first = words.split("\n", 1)[0] ?? "";
	const characters = codePoints(first);
	return first === ""
		? `a ${element.kind}`
		: `“${characters.length > 40 ? `${characters.slice(0, 39).join("")}…` : first}”`;
}

type Cell = Extract<CapturedElement, { kind: "cell" }>;

/** A header cell's text, if the table has that header and the cell is in the document and not empty. */
function headerText(byId: ReadonlyMap<string, CapturedElement>, id: string): string | undefined {
	const header = byId.get(id);
	const first = header?.kind === "cell" ? (header.text.split("\n", 1)[0] ?? "").trim() : "";
	return first === "" ? undefined : first;
}

/**
 * "row header × column header" where the table has headers (PLUGIN-DESIGN § 3), the position otherwise. A header
 * is read only from the document, so the label never shows a cell the member left out. The server's
 * `FigmaSelectionIndexer` names cells by the same rule.
 */
function cellLabel(cell: Cell, byId: ReadonlyMap<string, CapturedElement>): string {
	const table = byId.get(cell.parent);
	const tableId = cell.parent;
	const position = `Row ${cell.row + 1}, column ${cell.column + 1}`;
	// A header cell is named by its position: the corner is not its header.
	if (
		table?.kind === "table" &&
		((table.headerRow && cell.row === 0) || (table.headerColumn && cell.column === 0))
	) {
		return position;
	}
	const rowHeader =
		table?.kind === "table" && table.headerColumn && cell.column > 0
			? headerText(byId, `${tableId}/${cell.row}/0`)
			: undefined;
	const columnHeader =
		table?.kind === "table" && table.headerRow && cell.row > 0
			? headerText(byId, `${tableId}/0/${cell.column}`)
			: undefined;
	if (rowHeader === undefined && columnHeader === undefined) {
		return position;
	}
	return `${rowHeader ?? `Row ${cell.row + 1}`} × ${columnHeader ?? `column ${cell.column + 1}`}`;
}

/** A note's name, with the cell it sits in. The server's `FigmaSelectionIndexer` names a placed note the same way. */
function placedName(
	name: string,
	cell: string | undefined,
	byId: ReadonlyMap<string, CapturedElement>,
): string {
	const placed = cell === undefined ? undefined : byId.get(cell);
	return placed?.kind === "cell" ? `${name} in ${cellLabel(placed, byId)}` : name;
}

/**
 * A connector end's name, read once for each element: a long note costs its length once, however many connectors end
 * at it. The server's indexer reads each name once the same way.
 */
function endNames(): (element: CapturedElement | undefined) => string {
	const names = new Map<CapturedElement, string>();
	return (element) => {
		if (element === undefined) {
			return endName(undefined);
		}
		let name = names.get(element);
		if (name === undefined) {
			name = endName(element);
			names.set(element, name);
		}
		return name;
	};
}

function layout(
	element: Extract<CapturedElement, { kind: "section" | "sticky" | "shape" | "text" }>,
): string {
	const box = element.bounds;
	const details = [
		...(element.kind === "sticky" ? [element.displayedAuthor, element.color] : []),
		box ? "" + box.width + " × " + box.height + " at " + box.x + ", " + box.y : undefined,
	].filter(Boolean);
	return details.length === 0 ? "" : " (" + details.join(" · ") + ")";
}

function rowText(
	element: CapturedElement,
	byId: ReadonlyMap<string, CapturedElement>,
	nameOf: (element: CapturedElement | undefined) => string,
): string {
	switch (element.kind) {
		case "section": {
			return `Section: ${shown(element.name)}${layout(element)}`;
		}
		case "table": {
			return `Table, ${count(element.rows, "row", "rows")} × ${count(element.columns, "column", "columns")}`;
		}
		case "cell": {
			return `${cellLabel(element, byId)}: ${shown(element.text)}`;
		}
		case "sticky": {
			return `${placedName("Sticky note", element.cell, byId)}: ${shown(element.text)}${layout(element)}`;
		}
		case "shape": {
			return `${placedName("Shape", element.cell, byId)}: ${shown(element.text)}${layout(element)}`;
		}
		case "text": {
			return `${placedName("Text", element.cell, byId)}: ${shown(element.text)}${layout(element)}`;
		}
		case "connector": {
			// Every line of the label on one line, as the server's indexer writes it.
			const joined = element.text
				.split("\n")
				.filter((line) => line !== "")
				.join(" ");
			const label = joined === "" ? "Connector" : `Connector “${joined}”`;
			const from = nameOf(element.from === null ? undefined : byId.get(element.from));
			const to = nameOf(element.to === null ? undefined : byId.get(element.to));
			return `${label} from ${from} to ${to}`;
		}
	}
}

const NOTE: Record<SelectionDocument["limitations"][number]["code"], (value: number) => string> = {
	HIDDEN: (value) => `${count(value, "hidden layer is", "hidden layers are")} left out.`,
	EXCLUDED: (value) => `${count(value, "item", "items")} you left out.`,
	IMAGE: (value) => `${count(value, "image is", "images are")} left out.`,
	MEDIA: (value) => `${count(value, "video or GIF is", "videos and GIFs are")} left out.`,
	EMBED: (value) => `${count(value, "embed is", "embeds are")} left out.`,
	WIDGET: (value) => `${count(value, "widget is", "widgets are")} left out.`,
	DRAWING: (value) =>
		`${count(value, "drawing is", "drawings are")} left out, so arrows drawn by hand do not count.`,
	STAMP: (value) => `${count(value, "stamp is", "stamps are")} left out.`,
	NOT_PLACED: (value) =>
		`${count(value, "note is", "notes are")} on a table but in no one cell, so Hephaestus does not know ${value === 1 ? "its" : "their"} row and column.`,
	NOT_CAPTURED: (value) =>
		`${count(value, "item is", "items are")} left out because Hephaestus cannot read ${value === 1 ? "it" : "them"}.`,
};

/**
 * Exactly what Get feedback would send, in the panel's words. `offered` is the same selection with nothing left out,
 * so a row the member left out stays in the list and can be included again.
 */
export function previewOf(
	document: SelectionDocument,
	offered: SelectionDocument = document,
): Preview {
	const sent = new Map(document.elements.map((element) => [element.id, element]));
	const all = new Map(offered.elements.map((element) => [element.id, element]));
	const parentOf = (element: CapturedElement) =>
		element.parent === null ? undefined : all.get(element.parent);
	const depth = (element: CapturedElement): number => {
		const parent = parentOf(element);
		return parent === undefined ? 0 : depth(parent) + 1;
	};
	const locked = (element: CapturedElement): boolean => {
		const parent = parentOf(element);
		return parent !== undefined && (!sent.has(parent.id) || locked(parent));
	};
	const nameOf = endNames();
	return {
		rows: offered.elements.map((element) => {
			const included = sent.get(element.id);
			return {
				id: element.id,
				depth: depth(element),
				// A row in the document reads as Hephaestus would store it; a row left out reads as offered.
				text: rowText(included ?? element, included === undefined ? all : sent, nameOf),
				included: included !== undefined,
				locked: locked(element),
				...(element.kind === "table"
					? { headers: { row: element.headerRow, column: element.headerColumn } }
					: {}),
			};
		}),
		notes: document.limitations.map(({ code, count: value }) => NOTE[code](value)),
		tooLarge:
			document.elements.length > ELEMENT_LIMIT ||
			new TextEncoder().encode(JSON.stringify(document)).byteLength > DOCUMENT_BYTE_LIMIT,
	};
}
