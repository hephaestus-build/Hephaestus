import { useSearch } from "@tanstack/react-router";

import type { RecordRef } from "@/domain/reviews/review-runs";
import { recordSelection } from "./record-selection";
import { isSameSelection, parseSelectionSearch, readSelection } from "./review-selection";

/**
 * Whether the record is the one every table is narrowed to, read from the address, so a row can mark
 * itself as the tracked one. Track in the menu of the row reads the same.
 */
export function useTracked(record: RecordRef): boolean {
	const current = useSearch({
		strict: false,
		select: (search) => readSelection(parseSelectionSearch(search)),
	});
	const selection = recordSelection(record);
	return selection !== undefined && isSameSelection(current, selection);
}
