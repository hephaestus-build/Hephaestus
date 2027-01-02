import type { ReactNode } from "react";

import type { FacetSource } from "@/areas/reviews/runs/admin/facet-source";
import { CHECK_MARK_DEFS, type CheckMarkKind } from "@/areas/reviews/vocabulary/check-mark-defs";
import { ReferenceFilterPill } from "@/components/patterns/results/ReferenceFilterPill";
import { statusFacetOptions } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/domain/reviews/outcome-defs";
import { SEVERITY_DEFS } from "@/domain/reviews/severity-defs";
import { nonEmpty } from "@/lib/search-params";

import { listFacet } from "@/components/patterns/results/AppliedFacetPills";
import type { PracticeFacetOption } from "./practice-facet";
import { clearedScopeFilters, hasAppliedScope, readScope } from "./review-scope";
import type { ChecksSearch } from "./review-search";
import { ReviewFilterBar } from "./ReviewFilterBar";
import type { OwnOrder, ScopeRecordFilter } from "./ReviewScopeFilters";

const OUTCOME_OPTIONS = statusFacetOptions(OUTCOME_DEFS);
const SEVERITY_OPTIONS = statusFacetOptions(SEVERITY_DEFS);

export interface CheckSearch {
	markedIncorrect?: boolean;
	accepted?: boolean;
}

const MARK_FILTERS: readonly { kind: CheckMarkKind; key: "markedIncorrect" | "accepted" }[] = [
	{ kind: "INCORRECT", key: "markedIncorrect" },
	{ kind: "ACCEPTED", key: "accepted" },
];

export function markFilterPills(
	search: CheckSearch,
	onPatch: (patch: CheckSearch) => void,
): ReactNode {
	return MARK_FILTERS.map(({ kind, key }) => {
		const value = search[key];
		return (
			value !== undefined && (
				<ReferenceFilterPill
					key={key}
					label={CHECK_MARK_DEFS[kind].label}
					value={value ? "Only" : "Excluded"}
					onClear={() => onPatch({ [key]: undefined })}
				/>
			)
		);
	});
}

export function hasMarkFilter(search: CheckSearch): boolean {
	return search.markedIncorrect !== undefined || search.accepted !== undefined;
}

/**
 * "Most actionable first": no time order, so this list offers it after the shared ones, in the scope
 * bar's order select, and keeps it to itself.
 */
export function actionableOrder(
	search: ChecksSearch,
	onPatch: (patch: Partial<ChecksSearch>) => void,
): OwnOrder {
	return {
		item: { value: "ACTIONABILITY", label: "Most actionable first" },
		active: search.order === "ACTIONABILITY",
		onSelect: () => onPatch({ order: "ACTIONABILITY" }),
	};
}

/**
 * The facets this list owns, cleared: what the toolbar's Reset clears. `order` is excluded, because
 * sorting does not narrow anything, and the shared scope is excluded, because "Clear scope" owns it.
 */
export function clearedResultFacets(): Partial<ChecksSearch> {
	return {
		outcome: undefined,
		severity: undefined,
		currentness: undefined,
		markedIncorrect: undefined,
		accepted: undefined,
	};
}

export function clearedCheckFilters(): Partial<ChecksSearch> {
	return { ...clearedResultFacets(), ...clearedScopeFilters() };
}

function hasResultFacet(search: ChecksSearch): boolean {
	return (
		(search.outcome?.length ?? 0) > 0 ||
		(search.severity?.length ?? 0) > 0 ||
		search.currentness !== undefined ||
		hasMarkFilter(search)
	);
}

export function hasCheckFilter(search: ChecksSearch): boolean {
	return hasResultFacet(search) || hasAppliedScope("checks", readScope(search));
}

export interface CheckFiltersProps {
	search: ChecksSearch;
	onPatch: (patch: Partial<ChecksSearch>) => void;
	onReset: () => void;
	onClearScope: () => void;
	groups: FacetSource;
	practices: FacetSource<PracticeFacetOption>;
	total: number | undefined;
	record?: ScopeRecordFilter;
}

export function CheckFilters({
	search,
	onPatch,
	onReset,
	onClearScope,
	groups,
	practices,
	total,
	record,
}: CheckFiltersProps) {
	const outcome = listFacet("Outcome", OUTCOME_OPTIONS, search.outcome, (values) =>
		onPatch({ outcome: nonEmpty(values) }),
	);
	const severity = listFacet("Severity", SEVERITY_OPTIONS, search.severity, (values) =>
		onPatch({ severity: nonEmpty(values) }),
	);
	return (
		<ReviewFilterBar
			tab="checks"
			scope={readScope(search)}
			onChange={onPatch}
			onClearScope={onClearScope}
			dateTitle="Recorded"
			groups={groups}
			practices={practices}
			record={record}
			ownOrder={actionableOrder(search, onPatch)}
			facets={
				<>
					{outcome.control}
					{severity.control}
				</>
			}
			pills={[...outcome.pills, ...severity.pills]}
			referencePills={markFilterPills(search, onPatch)}
			hasFacet={hasResultFacet(search)}
			onReset={onReset}
			total={total}
			noun={["check", "checks"]}
		/>
	);
}
