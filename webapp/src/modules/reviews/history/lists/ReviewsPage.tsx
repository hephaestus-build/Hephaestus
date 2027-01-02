import type { ReactNode } from "react";
import { ListRefresh, ListRows } from "@/components/patterns/results/ListRefresh";
import { ItemScope } from "@/domain/items/ItemReference";
import { describeText, referenceScope } from "@/domain/items/ladder";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";

import type { ItemRef, ReviewSummary } from "@/api/types.gen";
import { ReviewIcon } from "@/components/icons/concept-icons";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import type { FacetSource } from "@/modules/reviews/history/facet-source";
import {
	ReviewDayTable,
	ReviewDayTableSkeleton,
} from "@/modules/reviews/history/lists/ReviewDayTable";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import type { PracticeFacetOption } from "@/modules/reviews/history/practice-facet";
import { clearedScope } from "@/modules/reviews/history/review-scope";
import type { ScopeRecordFilter } from "@/modules/reviews/history/ReviewScopeFilters";
import {
	REQUEST_BLOCKED,
	type RowReviewRequest,
} from "@/modules/reviews/requests/RequestReviewAction";
import { REVIEW_PAGE_SIZE, type ReviewsSearch } from "./review-search";
import {
	clearedReviewFacets,
	clearedReviewFilters,
	hasReviewFilter,
	ReviewFilters,
} from "./ReviewFilters";
import { REVIEW_SUMMARY_COLUMNS, ReviewSummaryRow, reviewListedDate } from "./ReviewSummaryRow";

export interface ReviewRequestActions {
	canRequest: (item: ItemRef) => boolean;
	onRequest: (itemId: string) => void;
	isRequesting: (itemId: string) => boolean;
}

function rowReviewRequest(
	actions: ReviewRequestActions,
	item: ItemRef,
	activeItems: ReadonlySet<string>,
): RowReviewRequest {
	if (!isAvailableReference(item.reference)) {
		return { blocked: REQUEST_BLOCKED.noWork };
	}
	if (!actions.canRequest(item)) {
		return {
			blocked:
				item.kind === ITEM_KIND.repository || item.kind === ITEM_KIND.project
					? REQUEST_BLOCKED.repository
					: REQUEST_BLOCKED.kind,
		};
	}
	return {
		onRequest: () => actions.onRequest(item.id),
		requesting: actions.isRequesting(item.id),
		blocked: activeItems.has(item.id) ? REQUEST_BLOCKED.active : undefined,
	};
}

function activeItemsOf(reviews: readonly ReviewSummary[]): ReadonlySet<string> {
	return new Set(
		reviews.flatMap((review) =>
			review.status === "QUEUED" || review.status === "RUNNING" ? [review.item.id] : [],
		),
	);
}

export interface ReviewsPageProps {
	workspaceSlug: string;
	search: ReviewsSearch;
	onSearchChange: (patch: Partial<ReviewsSearch>) => void;
	reviews: PagedListState<ReviewSummary>;
	requestReview?: ReviewRequestActions;
	/**
	 * The answer to the last ask from a row, drawn by the route: why it started nothing, or the way to
	 * the review it created, which the filtered list may not show.
	 */
	requestOutcome?: ReactNode;
	record?: ScopeRecordFilter;
	practices: FacetSource<PracticeFacetOption>;
	openReviewId?: string;
}

function listLabel(order: ReviewsSearch["order"]): string {
	return order === "OLDEST" ? "Practice reviews, oldest first" : "Practice reviews, newest first";
}

// Created dates include queue time; Requested would mislabel reviews started by other origins.
const TIME_LABEL = "Created";

export function ReviewsPage({
	workspaceSlug,
	search,
	onSearchChange,
	reviews,
	requestReview,
	requestOutcome,
	record,
	practices,
	openReviewId,
}: ReviewsPageProps) {
	const rows = reviews.status === "ready" ? reviews.rows : [];
	const references = rows.map(({ item }) => item.reference);
	const scope = referenceScope(references);
	const activeItems = activeItemsOf(rows);
	const hasFilter = hasReviewFilter(search);
	const reset = () => onSearchChange(clearedReviewFilters());
	const label = listLabel(search.order);
	let checks: ReactNode;
	if (reviews.status === "error") {
		checks = (
			<QueryErrorAlert
				error={reviews.error}
				title="We could not load reviews"
				pending={reviews.pending}
				onRetry={reviews.onRetry}
			/>
		);
	} else if (reviews.status === "loading") {
		checks = (
			<ReviewDayTableSkeleton
				aria-label={label}
				timeLabel={TIME_LABEL}
				columns={REVIEW_SUMMARY_COLUMNS}
				rows={REVIEW_PAGE_SIZE}
			/>
		);
	} else {
		checks = (
			<>
				<ListRefresh failure={reviews.refreshFailure} noun="reviews" />
				<ListRows stale={reviews.isStale}>
					<ItemScope items={references}>
						<ReviewDayTable
							aria-label={label}
							timeLabel={TIME_LABEL}
							columns={REVIEW_SUMMARY_COLUMNS}
							reviews={rows}
							dateOf={reviewListedDate}
							reviewKey={(review) => review.id}
							loadingMore={reviews.isLoadingMore ? LOADING_MORE_ROWS : undefined}
							renderRow={(review) => {
								const workName = describeText(review.item.reference, "short", undefined, scope);
								return (
									<ReviewSummaryRow
										workspaceSlug={workspaceSlug}
										workName={workName}
										review={review}
										open={review.id === openReviewId}
										request={
											requestReview && rowReviewRequest(requestReview, review.item, activeItems)
										}
									/>
								);
							}}
							empty={
								<EmptyState
									variant="plain"
									icon={<ReviewIcon />}
									title={hasFilter ? "No reviews match these filters" : "No reviews yet"}
									description={
										hasFilter
											? "Change or clear the filters to see more."
											: "Reviews appear when an event on the work starts one, when a recurring check runs, or when someone requests one."
									}
									action={
										hasFilter && (
											<Button variant="outline" size="sm" onClick={reset}>
												Clear all filters
											</Button>
										)
									}
								/>
							}
						/>
					</ItemScope>
				</ListRows>
				{rows.length > 0 && <LoadMore {...reviews} items="more reviews" />}
			</>
		);
	}

	return (
		<section aria-label="Practice reviews" className="space-y-4">
			<ReviewFilters
				record={record}
				search={search}
				onPatch={onSearchChange}
				onReset={() => onSearchChange(clearedReviewFacets())}
				onClearScope={() => onSearchChange(clearedScope())}
				practices={practices}
				total={reviews.status === "ready" && reviews.isStale !== true ? reviews.total : undefined}
			/>
			{requestOutcome}
			{checks}
		</section>
	);
}
