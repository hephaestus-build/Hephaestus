import type { FacetSource } from "@/areas/reviews/admin/practice-reviews/facet-source";
import { ReferenceFilterPill } from "@/components/patterns/results/ReferenceFilterPill";
import { statusFacetOptions } from "@/components/patterns/status/status-def";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { nonEmpty } from "@/lib/search-params";

import { listFacet } from "@/areas/reviews/vocabulary/AppliedFacetPills";
import type { PracticeFacetOption } from "./ResultFilters";
import { QUEUE_STATE_LABELS } from "./review-queue";
import { clearedScopeFilters, hasAppliedScope, readScope } from "./review-scope";
import type { ReviewsSearch } from "./review-search";
import { ReviewFilterBar } from "./ReviewFilterBar";
import type { ScopeRecordFilter } from "./ReviewScopeFilters";

const STATUS_OPTIONS = statusFacetOptions(REVIEW_STATUS_DEFS);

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
		search.liveOnly === true
	);
}

export function hasReviewFilter(search: ReviewsSearch): boolean {
	return hasReviewFacet(search) || hasAppliedScope("reviews", readScope(search));
}

export function clearedReviewFacets(): Partial<ReviewsSearch> {
	return { status: undefined, queueState: undefined, kind: undefined, liveOnly: undefined };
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
}: ReviewFiltersProps) {
	const status = listFacet("Status", STATUS_OPTIONS, search.status, (values) =>
		onPatch({ status: nonEmpty(values) }),
	);
	return (
		<ReviewFilterBar
			tab="reviews"
			scope={readScope(search)}
			onChange={onPatch}
			onClearScope={onClearScope}
			dateTitle="Created"
			groups={groups}
			practices={practices}
			record={record}
			facets={status.control}
			pills={status.pills}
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
				</>
			}
			hasFacet={hasReviewFacet(search)}
			onReset={onReset}
			total={total}
			noun={["review", "reviews"]}
		/>
	);
}
