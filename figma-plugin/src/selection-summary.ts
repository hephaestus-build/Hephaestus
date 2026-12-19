import { readAs } from "./capture.ts";

/** The node fields the summary reads. Nothing else of a node is read, and no text leaves this module. */
export interface SummaryNode {
	readonly type: string;
	readonly visible?: boolean;
	/** FigJam's "Hide section": its children are hidden, whatever their own `visible` says. */
	readonly sectionContentsHidden?: boolean;
	readonly children?: readonly SummaryNode[];
	/** A FigJam table has no `children`: its cells are counted from its rows and columns. */
	readonly numRows?: number;
	readonly numColumns?: number;
	/** A table without it gives no cell text, and the capture leaves it out. */
	readonly cellAt?: unknown;
}

/**
 * The selection that Hephaestus reads: a selected table cell stands for its whole table, which is read once and in the
 * cell's place. Figma selects a cell as a node of its own, and the capture reads a table only whole. A table whose
 * section, frame or group is also selected is read there, not twice. `widened` says that a cell became its table.
 */
export function withWholeTables<T extends { readonly id: string; readonly type: string }>(
	selection: readonly T[],
	parentOf: (node: T) => T | undefined,
): { nodes: T[]; widened: boolean } {
	const selected = new Set(selection.map(({ id }) => id));
	const insideSelected = (node: T) => {
		for (let parent = parentOf(node); parent !== undefined; parent = parentOf(parent)) {
			if (selected.has(parent.id)) {
				return true;
			}
		}
		return false;
	};
	const nodes: T[] = [];
	let widened = false;
	for (const node of selection) {
		const parent = node.type === "TABLE_CELL" ? parentOf(node) : undefined;
		const table = parent?.type === "TABLE" ? parent : undefined;
		widened ||= table !== undefined;
		const read = table ?? node;
		if (
			!(table !== undefined && insideSelected(table)) &&
			!nodes.some(({ id }) => id === read.id)
		) {
			nodes.push(read);
		}
	}
	return { nodes, widened };
}

/** The January limit on elements in one version (CONTRACT § 3). */
export const ELEMENT_LIMIT = 5000;

export type SelectionSummary =
	/** The open file is not a FigJam board, the only kind that the capture reads. */
	| { kind: "NOT_FIGJAM" }
	| { kind: "EMPTY" }
	| { kind: "ALL_HIDDEN"; hidden: number }
	| { kind: "UNSUPPORTED"; notCaptured: number }
	| { kind: "TOO_LARGE"; elements: number }
	| { kind: "READY"; selected: number; elements: number; notCaptured: number; hidden: number };

/**
 * What the selection holds, as counts only, counted as the capture reads it: a group or a frame adds no item, a table
 * counts itself and each cell, and a node the capture leaves out is counted once as not captured. Hidden nodes and
 * everything below them are counted and left out.
 */
export function summarizeSelection(
	selection: readonly SummaryNode[],
): Exclude<SelectionSummary, { kind: "NOT_FIGJAM" }> {
	if (selection.length === 0) {
		return { kind: "EMPTY" };
	}
	let elements = 0;
	let notCaptured = 0;
	let hidden = 0;
	// The same reading as the capture's (`readAs`): a group or a frame adds no item, and a node the capture leaves out
	// is counted once and not read below.
	const visit = (node: SummaryNode) => {
		if (node.visible === false) {
			hidden += 1;
			return;
		}
		const how = readAs(node);
		if (how === "table") {
			elements += 1 + (node.numRows ?? 0) * (node.numColumns ?? 0);
			return;
		}
		if (how === "left-out") {
			notCaptured += 1;
			return;
		}
		if (how === "element" || node.type === "SECTION") {
			elements += 1;
		}
		if (node.sectionContentsHidden === true) {
			hidden += node.children?.length ?? 0;
			return;
		}
		for (const child of node.children ?? []) {
			visit(child);
		}
	};
	for (const node of selection) {
		visit(node);
	}
	if (elements === 0) {
		return notCaptured === 0
			? { kind: "ALL_HIDDEN", hidden }
			: { kind: "UNSUPPORTED", notCaptured };
	}
	if (elements > ELEMENT_LIMIT) {
		return { kind: "TOO_LARGE", elements };
	}
	return { kind: "READY", selected: selection.length, elements, notCaptured, hidden };
}
