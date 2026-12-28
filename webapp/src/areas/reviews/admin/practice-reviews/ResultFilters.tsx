import type { ReactNode } from "react";

import type { Practice } from "@/api/types.gen";

import type { FacetSource } from "@/areas/reviews/admin/practice-reviews/facet-source";
import { RESULT_MARK_DEFS, type ResultMarkKind } from "@/areas/reviews/vocabulary/result-mark-defs";
import type { FacetOption } from "@/components/patterns/results/FacetMultiSelect";
import { ReferenceFilterPill } from "@/components/patterns/results/ReferenceFilterPill";
import { statusFacetOptions } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { nonEmpty } from "@/lib/search-params";

import { listFacet } from "@/areas/reviews/vocabulary/AppliedFacetPills";
import { clearedScopeFilters, hasAppliedScope, readScope } from "./review-scope";
import type { ResultsSearch } from "./review-search";
import { ReviewFilterBar } from "./ReviewFilterBar";
import type { OwnOrder, ScopeRecordFilter } from "./ReviewScopeFilters";

const OUTCOME_OPTIONS = statusFacetOptions(OUTCOME_DEFS);
const SEVERITY_OPTIONS = statusFacetOptions(SEVERITY_DEFS);

export interface ObservationSearch {
	markedIncorrect?: boolean;
	accepted?: boolean;
}

const MARK_FILTERS: readonly { kind: ResultMarkKind; key: "markedIncorrect" | "accepted" }[] = [
	{ kind: "INCORRECT", key: "markedIncorrect" },
	{ kind: "ACCEPTED", key: "accepted" },
];

export function markFilterPills(
	search: ObservationSearch,
	onPatch: (patch: ObservationSearch) => void,
): ReactNode {
	return MARK_FILTERS.map(({ kind, key }) => {
		const value = search[key];
		return (
			value !== undefined && (
				<ReferenceFilterPill
					key={key}
					label={RESULT_MARK_DEFS[kind].label}
					value={value ? "Only" : "Excluded"}
					onClear={() => onPatch({ [key]: undefined })}
				/>
			)
		);
	});
}

export function hasObservationFilter(search: ObservationSearch): boolean {
	return search.markedIncorrect !== undefined || search.accepted !== undefined;
}

/**
 * "Most actionable first": no time order, so this list offers it after the shared ones, in the scope
 * bar's order select, and keeps it to itself.
 */
export function actionableOrder(
	search: ResultsSearch,
	onPatch: (patch: Partial<ResultsSearch>) => void,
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
export function clearedResultFacets(): Partial<ResultsSearch> {
	return {
		outcome: undefined,
		severity: undefined,
		currentness: undefined,
		markedIncorrect: undefined,
		accepted: undefined,
	};
}

export function clearedResultFilters(): Partial<ResultsSearch> {
	return { ...clearedResultFacets(), ...clearedScopeFilters() };
}

function hasResultFacet(search: ResultsSearch): boolean {
	return (
		(search.outcome?.length ?? 0) > 0 ||
		(search.severity?.length ?? 0) > 0 ||
		search.currentness !== undefined ||
		hasObservationFilter(search)
	);
}

export function hasResultFilter(search: ResultsSearch): boolean {
	return hasResultFacet(search) || hasAppliedScope("results", readScope(search));
}

interface NamedGroup {
	slug: string;
	name: string;
}

export function groupFacetOptions(groups: readonly NamedGroup[] | undefined): FacetOption[] {
	return (groups ?? []).map((group) => ({ value: group.slug, label: group.name }));
}

export interface PracticeFacetOption extends FacetOption {
	practiceId?: string;
	groupSlug?: string;
	turnedOff?: boolean;
}

export function practiceFacetOptions(
	practices:
		| readonly Pick<Practice, "id" | "slug" | "groupSlug" | "currentVersion" | "feedbackMode">[]
		| undefined,
	groups: readonly NamedGroup[] | undefined,
): PracticeFacetOption[] {
	return (practices ?? []).map((practice) => ({
		value: practice.slug,
		practiceId: practice.id,
		label: practice.currentVersion.name ?? practice.slug,
		description: (groups ?? []).find((group) => group.slug === practice.groupSlug)?.name,
		groupSlug: practice.groupSlug ?? undefined,
		turnedOff: practice.feedbackMode.effective === "OFF",
	}));
}

export interface ResultFiltersProps {
	search: ResultsSearch;
	onPatch: (patch: Partial<ResultsSearch>) => void;
	onReset: () => void;
	onClearScope: () => void;
	groups: FacetSource;
	practices: FacetSource<PracticeFacetOption>;
	total: number | undefined;
	record?: ScopeRecordFilter;
}

export function ResultFilters({
	search,
	onPatch,
	onReset,
	onClearScope,
	groups,
	practices,
	total,
	record,
}: ResultFiltersProps) {
	const outcome = listFacet("Outcome", OUTCOME_OPTIONS, search.outcome, (values) =>
		onPatch({ outcome: nonEmpty(values) }),
	);
	const severity = listFacet("Severity", SEVERITY_OPTIONS, search.severity, (values) =>
		onPatch({ severity: nonEmpty(values) }),
	);
	return (
		<ReviewFilterBar
			tab="results"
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
			noun={["observation", "observations"]}
		/>
	);
}
