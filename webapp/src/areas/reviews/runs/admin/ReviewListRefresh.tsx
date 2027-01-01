import type { ReactNode } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

/** The failed read beside the rows it could not update, including a loaded empty list. */
export function ReviewListRefresh({
	failure,
	noun,
}: {
	failure: RefreshFailure | undefined;
	noun: string;
}) {
	return failure === undefined ? null : (
		<QueryErrorAlert title={`We could not refresh ${noun}`} {...failure} />
	);
}

/**
 * The rows of a list. While the list for new filters is on its way, the earlier rows stay, marked
 * stale, so the row that gave a command keeps the focus.
 */
export function ReviewListRows({
	stale = false,
	children,
}: {
	stale?: boolean;
	children: ReactNode;
}) {
	return (
		<div className="contents" aria-busy={stale || undefined} data-stale={stale}>
			{children}
		</div>
	);
}
