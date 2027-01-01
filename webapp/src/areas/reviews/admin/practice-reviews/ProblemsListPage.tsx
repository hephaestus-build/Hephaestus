import type { ReviewProblem } from "@/api/types.gen";
import type { FacetSource } from "@/areas/reviews/admin/practice-reviews/facet-source";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";
import { ReviewListRefresh, ReviewListRows } from "./ReviewListRefresh";

import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import type { PracticeFacetOption } from "./CheckFilters";
import {
	clearedProblemFacets,
	clearedProblemFilters,
	hasProblemFilter,
	ProblemFilters,
} from "./ProblemFilters";
import { ProblemRows, type ProblemRowsState } from "./ProblemRows";
import { clearedScope } from "./review-scope";
import type { ProblemsSearch } from "./review-search";
import type { ScopeRecordFilter } from "./ReviewScopeFilters";

export interface ProblemsListPageProps {
	search: ProblemsSearch;
	onSearchChange: (patch: Partial<ProblemsSearch>) => void;
	problems: PagedListState<ReviewProblem>;
	groups: FacetSource;
	practices: FacetSource<PracticeFacetOption>;
	record?: ScopeRecordFilter;
}

function problemsState(
	rows: ReviewProblem[],
	onClearFilters: (() => void) | undefined,
): ProblemRowsState {
	if (rows.length > 0) {
		return { status: "ready", problems: rows };
	}
	return onClearFilters
		? { status: "empty", filtered: true, onClearFilters }
		: { status: "empty", filtered: false };
}

export function ProblemsListPage({
	search,
	onSearchChange,
	problems,
	groups,
	practices,
	record,
}: ProblemsListPageProps) {
	const rows = problems.status === "ready" ? problems.rows : [];
	const reset = () => onSearchChange(clearedProblemFilters());

	return (
		<section aria-label="Practice review problems" className="space-y-4">
			<ProblemFilters
				search={search}
				onPatch={onSearchChange}
				onReset={() => onSearchChange(clearedProblemFacets())}
				onClearScope={() => onSearchChange(clearedScope())}
				groups={groups}
				practices={practices}
				total={
					problems.status === "ready" && problems.isStale !== true ? problems.total : undefined
				}
				record={record}
			/>
			{problems.status !== "ready" && <ProblemRows state={problems} />}
			{problems.status === "ready" && (
				<>
					<ReviewListRefresh failure={problems.refreshFailure} noun="problems" />
					<ReviewListRows stale={problems.isStale}>
						<ProblemRows
							state={problemsState(rows, hasProblemFilter(search) ? reset : undefined)}
							loadingMore={problems.isLoadingMore ? LOADING_MORE_ROWS : undefined}
						/>
					</ReviewListRows>
					{rows.length > 0 && <LoadMore {...problems} items="more problems" />}
				</>
			)}
		</section>
	);
}
