import { ReferenceFilterPill } from "@/components/patterns/results/ReferenceFilterPill";
import { statusFacetOptions } from "@/components/patterns/status/status-def";
import { REVIEW_STATUS_DEFS } from "@/domain/reviews/review-status-defs";
import { nonEmpty } from "@/lib/search-params";
import type { FacetSource } from "@/modules/reviews/history/facet-source";

import { listFacet } from "@/components/patterns/results/AppliedFacetPills";
import type { PracticeFacetOption } from "@/modules/reviews/history/practice-facet";
import {
	clearedScopeFilters,
	hasAppliedScope,
	readScope,
} from "@/modules/reviews/history/review-scope";
import { ReviewFilterBar } from "@/modules/reviews/history/ReviewFilterBar";
import type { ScopeRecordFilter } from "@/modules/reviews/history/ReviewScopeFilters";
import { QUEUE_STATE_LABELS } from "./queue-filter";
import type { ReviewsSearch } from "./review-search";

const STATUS_OPTIONS = statusFacetOptions(REVIEW_STATUS_DEFS);

function hasReviewFacet(search: ReviewsSearch): boolean {
	return (search.status?.length ?? 0) > 0 || search.queueState !== undefined;
}

export function hasReviewFilter(search: ReviewsSearch): boolean {
	return hasReviewFacet(search) || hasAppliedScope("reviews", readScope(search));
}

export function clearedReviewFacets(): Partial<ReviewsSearch> {
	return { status: undefined, queueState: undefined };
}

export function clearedReviewFilters(): Partial<ReviewsSearch> {
	return { ...clearedReviewFacets(), ...clearedScopeFilters() };
}

export interface ReviewFiltersProps {
	search: ReviewsSearch;
	onPatch: (patch: Partial<ReviewsSearch>) => void;
	onReset: () => void;
	onClearScope: () => void;
	practices: FacetSource<PracticeFacetOption>;
	total: number | undefined;
	record?: ScopeRecordFilter;
}

export function ReviewFilters({
	search,
	onPatch,
	onReset,
	onClearScope,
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
			practices={practices}
			record={record}
			facets={status.control}
			pills={status.pills}
			referencePills={
				search.queueState !== undefined && (
					<ReferenceFilterPill
						label="Queue now"
						value={QUEUE_STATE_LABELS[search.queueState]}
						onClear={() => onPatch({ queueState: undefined })}
					/>
				)
			}
			hasFacet={hasReviewFacet(search)}
			onReset={onReset}
			total={total}
			noun={["review", "reviews"]}
		/>
	);
}
