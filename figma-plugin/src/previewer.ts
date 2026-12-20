import { captureSelection, type CaptureNode, type SelectionDocument } from "./capture.ts";
import type { PreviewRequest } from "./messages.ts";
import { TAGGABLE } from "./node-capabilities.ts";

export interface PreviewDocuments {
	/** Exactly what would be sent: the selection with the member's choices. */
	document: SelectionDocument;
	/** The same selection with nothing left out, so a left-out row can be included again. */
	offered: SelectionDocument;
	/** The selection changed since the member chose, so no choice was applied. */
	changed: boolean;
}

/**
 * The FigJam preview that the main thread sends: the documents, the node that a review is for (`root`) when the
 * selection is one section, frame or table, and `widened` when a selected cell was read as its whole table, so the
 * panel says so.
 */
export function figjamPreview(
	read: {
		readonly nodes: readonly { readonly id: string; readonly type: string }[];
		readonly widened: boolean;
	},
	documents: PreviewDocuments,
): { kind: "DOCUMENT"; root?: string; widened?: boolean } & PreviewDocuments {
	const [only] = read.nodes;
	return {
		kind: "DOCUMENT",
		...(read.nodes.length === 1 && only !== undefined && TAGGABLE.has(only.type)
			? { root: only.id }
			: {}),
		...documents,
		...(read.widened ? { widened: true } : {}),
	};
}

/**
 * Applies the member's choices only to the selection they were made on. A cell is left out by its row and column, so
 * after a row is inserted the same position names another cell. A request whose selection no longer captures to the
 * same document therefore applies no choice, and the panel says so. The last capture lives only while the panel is
 * open; nothing is written to the file.
 */
export function createPreviewer() {
	let shown: string | undefined;
	return (selection: readonly CaptureNode[], request: PreviewRequest): PreviewDocuments => {
		const plain = captureSelection(selection);
		const current = JSON.stringify(plain);
		const hasChoices = request.excluded.length > 0 || request.headers.length > 0;
		const changed = hasChoices && current !== shown;
		shown = current;
		if (!hasChoices || changed) {
			return { document: plain, offered: plain, changed };
		}
		const headers = new Map(
			request.headers.map(({ table, row, column }) => [table, { row, column }]),
		);
		const offered = captureSelection(selection, { headers });
		// Headers are detected on the whole table, as the panel shows them. Leaving a cell or a note out must not
		// change them, or the member would send other headers than the ticked ones.
		const ticked = new Map(headers);
		for (const element of offered.elements) {
			if (element.kind === "table" && !ticked.has(element.id)) {
				ticked.set(element.id, { row: element.headerRow, column: element.headerColumn });
			}
		}
		return {
			document: captureSelection(selection, {
				excluded: new Set(request.excluded),
				headers: ticked,
			}),
			offered,
			changed: false,
		};
	};
}
