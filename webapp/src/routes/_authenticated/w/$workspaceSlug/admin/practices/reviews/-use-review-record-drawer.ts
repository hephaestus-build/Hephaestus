import { useSearch } from "@tanstack/react-router";
import { recordLevel, type RecordRef } from "@/areas/reviews/admin/practice-reviews/review-layers";
import { parsePracticeReviewLevels } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { useDrawerOpener } from "@/components/patterns/details/drawer/use-drawer-opener";
import { useSearchState } from "@/lib/search-params";

export function useReviewRecordDrawer() {
	const stack = useSearch({
		strict: false,
		select: (search) => parsePracticeReviewLevels(search.detail),
	});
	const controls = useDetailStack();
	const opener = useDrawerOpener(stack.length > 0);
	const setSearch = useSearchState();
	const openOverTrace = (record: RecordRef) => {
		const [trace, over] = stack;
		if (trace?.kind !== "trace") {
			return;
		}
		if (over === undefined) {
			void controls.push([recordLevel(record)]);
			return;
		}
		// The one level over the trace is swapped for the next record, not stacked on it: the sheet
		// over a trace is the deepest level.
		void setSearch(
			(previous) => ({
				...previous,
				detail: [detailStackKey(trace), detailStackKey(recordLevel(record))],
			}),
			{ state: true, replace: true },
		);
	};
	return { stack, opener, onClose: controls.close, onOpenOverTrace: openOverTrace };
}
