import type { ReactNode } from "react";

import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { ResultCount } from "@/components/patterns/results/ResultCount";

import {
	type AppliedFacetPill,
	AppliedFacetPills,
} from "@/components/patterns/results/AppliedFacetPills";
import { hasAppliedScope } from "./review-scope";
import { ReviewScopeFilters, type ScopeFiltersProps } from "./ReviewScopeFilters";

export interface ReviewFilterBarProps extends ScopeFiltersProps {
	/** Clears every part of the shared scope, on this tab and every tab after it. */
	onClearScope: () => void;
	/** Every facet of the tab, and its sort where it has one, in the order the row shows them. */
	facets: ReactNode;
	/** The pills of the tab's own facets, shown below the row. */
	pills: AppliedFacetPill[];
	/** Pills for filters with no control in the row, such as one a link set: "Finished after merge: Only". */
	referencePills?: ReactNode;
	/** Whether one of the tab's own facets narrows the list, which offers "Clear". */
	hasFacet: boolean;
	/** Clears the tab's own facets. The shared scope stays. */
	onReset: () => void;
	/** How many rows the filters select; absent while the answer is on its way. */
	total: number | undefined;
	/** Singular and plural of what the list counts. */
	noun: readonly [string, string];
}

export function ReviewFilterBar({
	onClearScope,
	facets,
	pills,
	referencePills,
	hasFacet,
	onReset,
	total,
	noun,
	...scopeProps
}: ReviewFilterBarProps) {
	const { tab, scope } = scopeProps;
	const hasFilter = hasFacet || hasAppliedScope(tab, scope);
	return (
		<>
			<ReviewScopeFilters {...scopeProps} onClear={onClearScope} />
			<div className="space-y-2">
				<FilterToolbar
					hasFilter={hasFacet}
					onReset={onReset}
					actions={<ResultCount total={total} noun={noun} hasFilter={hasFilter} />}
				>
					{facets}
				</FilterToolbar>
				<div className="flex flex-wrap gap-2 empty:hidden">
					<AppliedFacetPills pills={pills} />
					{referencePills}
				</div>
			</div>
		</>
	);
}
