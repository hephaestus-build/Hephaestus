import type { CapturedElement, SelectionDocument } from "./capture.ts";
import { ELEMENT_LIMIT } from "./selection-summary.ts";

/** The January limit on one snapshot (CONTRACT § 3). */
export const DOCUMENT_BYTE_LIMIT = 2 * 1024 * 1024;

export interface PreviewRow {
	/** How many captured parents the element has, for indentation. */
	depth: number;
	text: string;
}

export interface Preview {
	rows: PreviewRow[];
	/** What the capture left out, in words. */
	notes: string[];
	/** Whether the document is over the size Hephaestus accepts. */
	tooLarge: boolean;
}

function count(value: number, one: string, many: string): string {
	return value === 1 ? `1 ${one}` : `${value.toLocaleString("en")} ${many}`;
}

function shown(text: string): string {
	return text === "" ? "(empty)" : text;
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
	return first === ""
		? `a ${element.kind}`
		: `“${first.length > 40 ? `${first.slice(0, 39)}…` : first}”`;
}

function rowText(element: CapturedElement, byId: ReadonlyMap<string, CapturedElement>): string {
	switch (element.kind) {
		case "section": {
			return `Section: ${shown(element.name)}`;
		}
		case "table": {
			return `Table, ${count(element.rows, "row", "rows")} × ${count(element.columns, "column", "columns")}`;
		}
		case "cell": {
			return `Row ${element.row + 1}, column ${element.column + 1}: ${shown(element.text)}`;
		}
		case "sticky": {
			return `Sticky note: ${shown(element.text)}`;
		}
		case "shape": {
			return `Shape: ${shown(element.text)}`;
		}
		case "text": {
			return `Text: ${shown(element.text)}`;
		}
		case "connector": {
			const label = element.text === "" ? "Connector" : `Connector “${element.text}”`;
			const from = endName(element.from === null ? undefined : byId.get(element.from));
			const to = endName(element.to === null ? undefined : byId.get(element.to));
			return `${label} from ${from} to ${to}`;
		}
	}
}

const NOTE: Record<SelectionDocument["limitations"][number]["code"], (value: number) => string> = {
	HIDDEN: (value) => `${count(value, "hidden layer is", "hidden layers are")} left out.`,
	EXCLUDED: (value) => `${count(value, "item", "items")} you left out.`,
	NOT_CAPTURED: (value) =>
		`${count(value, "item is", "items are")} not captured: images, media, embeds, stamps, widgets and drawings.`,
};

/** Exactly what Request review would send, in the panel's words. */
export function previewOf(document: SelectionDocument): Preview {
	const byId = new Map(document.elements.map((element) => [element.id, element]));
	const depth = (element: CapturedElement): number => {
		const parent = element.parent === null ? undefined : byId.get(element.parent);
		return parent === undefined ? 0 : depth(parent) + 1;
	};
	return {
		rows: document.elements.map((element) => ({
			depth: depth(element),
			text: rowText(element, byId),
		})),
		notes: document.limitations.map(({ code, count: value }) => NOTE[code](value)),
		tooLarge:
			document.elements.length > ELEMENT_LIMIT ||
			new TextEncoder().encode(JSON.stringify(document)).byteLength > DOCUMENT_BYTE_LIMIT,
	};
}
