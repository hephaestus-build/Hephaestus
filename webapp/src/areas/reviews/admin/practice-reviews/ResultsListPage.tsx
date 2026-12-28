import type { ReactNode } from "react";
import { ReviewListRefresh } from "./ReviewListRefresh";

import type { ReviewResult } from "@/api/types.gen";
import type { FacetSource } from "@/areas/reviews/admin/practice-reviews/facet-source";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import {
	clearedResultFacets,
	clearedResultFilters,
	hasResultFilter,
	ResultFilters,
} from "./ResultFilters";
import { ResultRows, type ResultRowsState } from "./ResultRows";
import { clearedScope } from "./review-scope";
import type { ResultsSearch } from "./review-search";
import type { ScopeRecordFilter } from "./ReviewScopeFilters";

export interface ResultsListPageProps {
	search: ResultsSearch;
	onSearchChange: (patch: Partial<ResultsSearch>) => void;
	results: PagedListState<ReviewResult>;
	groups: FacetSource;
	practices: FacetSource;
	record?: ScopeRecordFilter;
	summary?: ReactNode;
}

function resultsState(
	rows: ReviewResult[],
	onClearFilters: (() => void) | undefined,
): ResultRowsState {
	if (rows.length > 0) {
		return { status: "ready", results: rows };
	}
	return onClearFilters
		? { status: "empty", filtered: true, onClearFilters }
		: { status: "empty", filtered: false };
}

export function ResultsListPage({
	search,
	onSearchChange,
	results,
	groups,
	practices,
	record,
	summary,
}: ResultsListPageProps) {
	const rows = results.status === "ready" ? results.rows : [];
	const hasFilter = hasResultFilter(search);
	const reset = () => onSearchChange(clearedResultFilters());
	const byDay = search.order !== "ACTIONABILITY";

	return (
		<section aria-label="Practice review observations" className="space-y-4">
			<ResultFilters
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
				total={results.status === "ready" ? results.total : undefined}
				record={record}
			/>
			{summary}
			{results.status !== "ready" && <ResultRows state={results} />}
			{results.status === "ready" && (
				<>
					<ReviewListRefresh failure={results.refreshFailure} noun="observations" />
					<ResultRows
						state={resultsState(rows, hasFilter ? reset : undefined)}
						byDay={byDay}
						loadingMore={results.isLoadingMore ? LOADING_MORE_ROWS : undefined}
					/>
					{rows.length > 0 && <LoadMore {...results} items="more observations" />}
				</>
			)}
		</section>
	);
}
