import type { FacetSource } from "@/areas/reviews/runs/admin/facet-source";
import { statusFacetOptions } from "@/components/patterns/status/status-def";
import { SEVERITY_DEFS } from "@/domain/reviews/severity-defs";
import { nonEmpty } from "@/lib/search-params";

import { listFacet } from "@/components/patterns/results/AppliedFacetPills";
import { hasMarkFilter, markFilterPills } from "./CheckFilters";
import type { PracticeFacetOption } from "./practice-facet";
import { clearedScopeFilters, hasAppliedScope, readScope } from "./review-scope";
import type { ProblemsSearch } from "./review-search";
import { ReviewFilterBar } from "./ReviewFilterBar";
import type { ScopeRecordFilter } from "./ReviewScopeFilters";

const SEVERITY_OPTIONS = statusFacetOptions(SEVERITY_DEFS);

export function clearedProblemFacets(): Partial<ProblemsSearch> {
	return {
		severity: undefined,
		currentness: undefined,
		markedIncorrect: undefined,
		accepted: undefined,
	};
}

export function clearedProblemFilters(): Partial<ProblemsSearch> {
	return { ...clearedProblemFacets(), ...clearedScopeFilters() };
}

function hasProblemFacet(search: ProblemsSearch): boolean {
	return (
		(search.severity?.length ?? 0) > 0 || search.currentness !== undefined || hasMarkFilter(search)
	);
}

export function hasProblemFilter(search: ProblemsSearch): boolean {
	return hasProblemFacet(search) || hasAppliedScope("problems", readScope(search));
}

export interface ProblemFiltersProps {
	search: ProblemsSearch;
	onPatch: (patch: Partial<ProblemsSearch>) => void;
	onReset: () => void;
	onClearScope: () => void;
	groups: FacetSource;
	practices: FacetSource<PracticeFacetOption>;
	total: number | undefined;
	record?: ScopeRecordFilter;
}

export function ProblemFilters({
	search,
	onPatch,
	onReset,
	onClearScope,
	groups,
	practices,
	total,
	record,
}: ProblemFiltersProps) {
	const severity = listFacet("Severity", SEVERITY_OPTIONS, search.severity, (values) =>
		onPatch({ severity: nonEmpty(values) }),
	);
	return (
		<ReviewFilterBar
			tab="problems"
			scope={readScope(search)}
			onChange={onPatch}
			onClearScope={onClearScope}
			dateTitle="Recorded"
			groups={groups}
			practices={practices}
			record={record}
			facets={severity.control}
			pills={severity.pills}
			referencePills={markFilterPills(search, onPatch)}
			hasFacet={hasProblemFacet(search)}
			onReset={onReset}
			total={total}
			noun={["problem", "problems"]}
		/>
	);
}
