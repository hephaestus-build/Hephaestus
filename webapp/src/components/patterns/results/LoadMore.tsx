import { useInView } from "motion/react";
import { useEffect, useEffectEvent, useId, useRef } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

/**
 * The placeholder rows a list draws for its next page while it loads: enough to read as the list
 * going on, not a whole page.
 */
export const LOADING_MORE_ROWS = 3;

export interface LoadMoreProps extends Omit<MorePages, "isLoadingMore" | "refreshFailure"> {
	/** Absent for a list that reveals rows it already holds, which never waits. */
	isLoadingMore?: boolean;
	/** What the next page contains, such as "earlier reviews" or "more files". */
	items: string;
	/** "We could not load earlier reviews", with no full stop: it titles the failure alert. */
	failedTitle?: string;
	/**
	 * Waits for a press instead of loading in view. Set it when content follows the list, which a
	 * list that grows by itself would keep out of reach.
	 */
	loadOnPress?: boolean;
}

/**
 * **Use it** after the last row of a list that grows in place.
 * **Not for** numbered pages. Use `Pagination`.
 *
 * The next page loads as the end scrolls into view, or on a press with `loadOnPress`. A failed page
 * keeps the loaded rows and loads again only from Retry. After the last page the end is empty.
 * While a page loads, the list draws `LOADING_MORE_ROWS` placeholders in the shape of its own rows.
 */
export function LoadMore({
	hasMore,
	isLoadingMore = false,
	isRefreshing = false,
	loadMoreError,
	onLoadMore,
	items,
	failedTitle,
	loadOnPress = false,
}: LoadMoreProps) {
	const endId = useId();
	const moreRef = useFocusOnLeave(endId);
	const retryRef = useFocusOnLeave(endId);
	const failed = loadMoreError != null;

	return (
		// Stays after the last page, so the focus of a press that loaded it has a place to stay.
		<div id={endId} tabIndex={-1} data-list-end className="w-full focus-visible:outline-hidden">
			{hasMore && !loadOnPress && (
				<LoadInView paused={isLoadingMore || isRefreshing || failed} onLoadMore={onLoadMore} />
			)}
			{failed && (
				<QueryErrorAlert
					error={loadMoreError}
					title={failedTitle ?? `We could not load ${items}`}
					pending={isLoadingMore}
					onRetry={onLoadMore}
					retryRef={retryRef}
				/>
			)}
			{hasMore && !failed && (
				<Button
					ref={moreRef}
					type="button"
					variant="outline"
					size="sm"
					pending={isLoadingMore}
					disabled={isRefreshing && !isLoadingMore}
					onClick={onLoadMore}
				>
					{isLoadingMore ? "Loading…" : `Show ${items}`}
				</Button>
			)}
		</div>
	);
}

function LoadInView({ paused, onLoadMore }: { paused: boolean; onLoadMore: () => void }) {
	const sentinel = useRef<HTMLDivElement>(null);
	// Start the next page before the reader reaches the end.
	const inView = useInView(sentinel, { margin: "0px 0px 240px 0px" });
	const loads = inView && !paused;
	const loadMore = useEffectEvent(() => onLoadMore());
	// The effect syncs with the viewport, an external system. It reruns after each page and after each
	// refresh while the end stays in view, so a short page still fills the viewport.
	useEffect(() => {
		if (loads) {
			loadMore();
		}
	}, [loads]);
	return <div ref={sentinel} />;
}
