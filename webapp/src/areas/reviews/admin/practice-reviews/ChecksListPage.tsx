import type { ReactNode } from "react";
import { ReviewListRefresh, ReviewListRows } from "./ReviewListRefresh";

import type { ReviewCheck } from "@/api/types.gen";
import type { FacetSource } from "@/areas/reviews/admin/practice-reviews/facet-source";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import {
	clearedResultFacets,
	clearedCheckFilters,
	hasCheckFilter,
	CheckFilters,
} from "./CheckFilters";
import { CheckRows, type CheckRowsState } from "./CheckRows";
import { clearedScope } from "./review-scope";
import type { ChecksSearch } from "./review-search";
import type { ScopeRecordFilter } from "./ReviewScopeFilters";

export interface ChecksListPageProps {
	search: ChecksSearch;
	onSearchChange: (patch: Partial<ChecksSearch>) => void;
	checks: PagedListState<ReviewCheck>;
	groups: FacetSource;
	practices: FacetSource;
	record?: ScopeRecordFilter;
	summary?: ReactNode;
}

function resultsState(
	rows: ReviewCheck[],
	onClearFilters: (() => void) | undefined,
): CheckRowsState {
	if (rows.length > 0) {
		return { status: "ready", checks: rows };
	}
	return onClearFilters
		? { status: "empty", filtered: true, onClearFilters }
		: { status: "empty", filtered: false };
}

export function ChecksListPage({
	search,
	onSearchChange,
	checks,
	groups,
	practices,
	record,
	summary,
}: ChecksListPageProps) {
	const rows = checks.status === "ready" ? checks.rows : [];
	const hasFilter = hasCheckFilter(search);
	const reset = () => onSearchChange(clearedCheckFilters());
	const byDay = search.order !== "ACTIONABILITY";

	return (
		<section aria-label="Practice review checks" className="space-y-4">
			<CheckFilters
				search={search}
				onPatch={onSearchChange}
				onReset={() => onSearchChange(clearedResultFacets())}
				// "Most actionable first" is this list's own, not the scope's, so it outlasts "Clear scope".
				onClearScope={() =>
					onSearchChange({
						...clearedScope(),
						order: search.order === "ACTIONABILITY" ? search.order : undefined,
					})
				}
				groups={groups}
				practices={practices}
				total={checks.status === "ready" && checks.isStale !== true ? checks.total : undefined}
				record={record}
			/>
			{summary}
			{checks.status !== "ready" && <CheckRows state={checks} />}
			{checks.status === "ready" && (
				<>
					<ReviewListRefresh failure={checks.refreshFailure} noun="checks" />
					<ReviewListRows stale={checks.isStale}>
						<CheckRows
							state={resultsState(rows, hasFilter ? reset : undefined)}
							byDay={byDay}
							loadingMore={checks.isLoadingMore ? LOADING_MORE_ROWS : undefined}
						/>
					</ReviewListRows>
					{rows.length > 0 && <LoadMore {...checks} items="more checks" />}
				</>
			)}
		</section>
	);
}
