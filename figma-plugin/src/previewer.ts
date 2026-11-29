import { captureSelection, type CaptureNode, type SelectionDocument } from "./capture.ts";
import type { PreviewRequest } from "./messages.ts";

export interface PreviewDocuments {
	/** Exactly what would be sent: the selection with the member's choices. */
	document: SelectionDocument;
	/** The same selection with nothing left out, so a left-out row can be included again. */
	offered: SelectionDocument;
	/** The selection changed since the member chose, so no choice was applied. */
	changed: boolean;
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
		return {
			document: captureSelection(selection, { excluded: new Set(request.excluded), headers }),
			offered: captureSelection(selection, { headers }),
			changed: false,
		};
	};
}
