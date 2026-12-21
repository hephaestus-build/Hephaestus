import { InfiniteListEnd } from "@/components/common/InfiniteListEnd";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

/** The end of a review list; the list above draws the next page's placeholders itself. */
export function EarlierReviews(more: MorePages) {
	return (
		<InfiniteListEnd
			{...more}
			moreLabel="View earlier reviews"
			failedLabel="We could not load earlier reviews."
		/>
	);
}
