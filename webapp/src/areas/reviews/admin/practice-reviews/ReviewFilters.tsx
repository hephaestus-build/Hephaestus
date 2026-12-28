import { useState } from "react";

import type { FacetSource } from "@/areas/reviews/admin/practice-reviews/facet-source";
import { RESULT_MARK_DEFS } from "@/areas/reviews/vocabulary/result-mark-defs";
import { DateRangeFacet } from "@/components/patterns/results/DateRangeFacet";
import type { FacetOption } from "@/components/patterns/results/FacetMultiSelect";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { ReferenceFilterPill } from "@/components/patterns/results/ReferenceFilterPill";
import { statusFacetOptions } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { fromDateRange, toDateRange } from "@/lib/date-range-search";
import { nonEmpty } from "@/lib/search-params";

import { listFacet } from "@/areas/reviews/vocabulary/AppliedFacetPills";
import type { PracticeFacetOption } from "./ResultFilters";
import { QUEUE_STATE_LABELS } from "./review-queue";
import { clearedScopeFilters, hasAppliedScope, readScope } from "./review-scope";
import { searchesResults, type ReviewsSearch } from "./review-search";
import { ReviewFilterBar } from "./ReviewFilterBar";
import type { ScopeRecordFilter } from "./ReviewScopeFilters";

const STATUS_OPTIONS = statusFacetOptions(REVIEW_STATUS_DEFS);
const ORIGINS = statusFacetOptions(REVIEW_ORIGIN_DEFS).filter((option) => option.value !== "TRIAL");
const OUTCOMES = statusFacetOptions(OUTCOME_DEFS);
const SEVERITIES = statusFacetOptions(SEVERITY_DEFS);
const MARKS = statusFacetOptions(RESULT_MARK_DEFS);
const PROBLEMS: FacetOption<"yes" | "no">[] = [
	{ value: "yes", label: "Has a problem" },
	{ value: "no", label: "No recorded problem" },
];

/** The review kind has no control in the row: a link sets it, and its pill clears it. */
const REVIEW_KIND_LABELS: Record<NonNullable<ReviewsSearch["kind"]>, string> = {
	ITEM: "Reviews of work",
	SCAN: "Repository reviews",
};

function hasReviewFacet(search: ReviewsSearch): boolean {
	return (
		(search.status?.length ?? 0) > 0 ||
		search.queueState !== undefined ||
		search.kind !== undefined ||
		search.liveOnly === true ||
		search.origin !== undefined ||
		search.batchId !== undefined ||
		search.failedPractice !== undefined ||
		search.mostActionable === true ||
		searchesResults(search)
	);
}

export function hasReviewFilter(search: ReviewsSearch): boolean {
	return hasReviewFacet(search) || hasAppliedScope("reviews", readScope(search));
}

export function clearedReviewFacets(): Partial<ReviewsSearch> {
	return {
		status: undefined,
		queueState: undefined,
		kind: undefined,
		origin: undefined,
		batchId: undefined,
		failedPractice: undefined,
		outcome: undefined,
		severity: undefined,
		mark: undefined,
		hasProblem: undefined,
		mostActionable: undefined,
		liveOnly: undefined,
	};
}

export function clearedReviewFilters(): Partial<ReviewsSearch> {
	return { ...clearedReviewFacets(), ...clearedScopeFilters() };
}

export interface ReviewFiltersProps {
	search: ReviewsSearch;
	onPatch: (patch: Partial<ReviewsSearch>) => void;
	onReset: () => void;
	onClearScope: () => void;
	groups: FacetSource;
	practices: FacetSource<PracticeFacetOption>;
	total: number | undefined;
	record?: ScopeRecordFilter;
	withResultFilters?: boolean;
}

function oneFacet<T extends string>(
	title: string,
	options: FacetOption<T>[],
	selected: T | undefined,
	change: (value: T | undefined) => void,
) {
	return listFacet(title, options, selected === undefined ? [] : [selected], (values) =>
		change(values.at(-1)),
	);
}

export function ReviewFilters({
	search,
	onPatch,
	onReset,
	onClearScope,
	groups,
	practices,
	total,
	record,
	withResultFilters = false,
}: ReviewFiltersProps) {
	const [showTurnedOff, setShowTurnedOff] = useState(false);
	const status = listFacet("Status", STATUS_OPTIONS, search.status, (values) =>
		onPatch({ status: nonEmpty(values) }),
	);
	const facets = [status];
	const origin = oneFacet("Started by", ORIGINS, search.origin, (value) =>
		onPatch({ origin: value }),
	);
	const availablePractices = practices.options.filter(
		(option) =>
			showTurnedOff ||
			option.turnedOff !== true ||
			search.practiceSlug?.includes(option.value) === true,
	);
	const practice = oneFacet("Practice", availablePractices, search.practiceSlug?.[0], (value) =>
		onPatch({
			practiceSlug: value === undefined ? undefined : [value],
			selectedPractice: undefined,
		}),
	);
	const problemChoice = search.hasProblem === true ? "yes" : "no";
	if (withResultFilters) {
		facets.push(
			oneFacet("Failed practice", practices.options, search.failedPractice, (failedPractice) =>
				onPatch({ failedPractice }),
			),
			oneFacet("Outcome", OUTCOMES, search.outcome, (outcome) => onPatch({ outcome })),
			oneFacet(
				"Problem",
				PROBLEMS,
				search.hasProblem === undefined ? undefined : problemChoice,
				(problem) => onPatch({ hasProblem: problem === undefined ? undefined : problem === "yes" }),
			),
			oneFacet("Severity", SEVERITIES, search.severity, (severity) => onPatch({ severity })),
			oneFacet("Mark", MARKS, search.mark, (mark) => onPatch({ mark })),
		);
	}
	const all = (
		<ReviewFilterBar
			tab="reviews"
			scope={readScope(search)}
			onChange={(patch) =>
				onPatch("order" in patch ? { ...patch, mostActionable: undefined } : patch)
			}
			onClearScope={onClearScope}
			dateTitle="Created"
			groups={groups}
			practices={practices}
			turnedOff={{ shown: showTurnedOff, change: setShowTurnedOff }}
			record={record}
			facets={(withResultFilters ? facets.slice(1) : facets).map((facet) => facet.control)}
			pills={[...facets, ...(withResultFilters ? [origin] : [])].flatMap((facet) => facet.pills)}
			ownOrder={
				withResultFilters
					? {
							item: { value: "ACTIONABILITY", label: "Most actionable first" },
							active: search.mostActionable === true,
							onSelect: () => onPatch({ mostActionable: true, order: undefined }),
						}
					: undefined
			}
			referencePills={
				<>
					{search.liveOnly && (
						<ReferenceFilterPill
							label="Kind"
							value="Live reviews"
							onClear={() => onPatch({ liveOnly: undefined })}
						/>
					)}
					{search.kind !== undefined && (
						<ReferenceFilterPill
							label="Kind"
							value={REVIEW_KIND_LABELS[search.kind]}
							onClear={() => onPatch({ kind: undefined })}
						/>
					)}
					{search.queueState !== undefined && (
						<ReferenceFilterPill
							label="Queue now"
							value={QUEUE_STATE_LABELS[search.queueState]}
							onClear={() => onPatch({ queueState: undefined })}
						/>
					)}
					{search.batchId !== undefined && (
						<ReferenceFilterPill
							label="Past work"
							value="Selected run"
							onClear={() => onPatch({ batchId: undefined })}
						/>
					)}
				</>
			}
			hasFacet={hasReviewFacet(search)}
			onReset={onReset}
			total={withResultFilters ? undefined : total}
			noun={["review", "reviews"]}
		/>
	);
	if (!withResultFilters) {
		return all;
	}
	const advanced = [
		...facets.slice(1).map((facet) => facet.pills.length > 0),
		(search.groupSlug?.length ?? 0) > 0,
		search.kind !== undefined,
		search.liveOnly === true,
		(search.practiceSlug?.length ?? 0) > 1,
		search.queueState !== undefined,
		search.batchId !== undefined,
		search.itemKind !== undefined ||
			(search.selected !== true &&
				(search.itemId !== undefined ||
					search.reviewId !== undefined ||
					search.resultId !== undefined ||
					search.feedbackId !== undefined)),
		search.order === "OLDEST" || search.mostActionable === true,
		showTurnedOff,
	].filter(Boolean).length;
	return (
		<Collapsible defaultOpen={advanced > 0}>
			<FilterToolbar
				hasFilter={hasReviewFilter(search)}
				onReset={() => onPatch(clearedReviewFilters())}
			>
				{status.control}
				{practice.control}
				{origin.control}
				<DateRangeFacet
					title="Period"
					value={toDateRange(readScope(search))}
					onChange={(range) => onPatch(fromDateRange(range))}
				/>
				<CollapsibleSummary>
					{advanced === 0 ? "More filters" : `More filters (${advanced})`}
				</CollapsibleSummary>
			</FilterToolbar>
			<CollapsibleContent className="mt-2">{all}</CollapsibleContent>
		</Collapsible>
	);
}
