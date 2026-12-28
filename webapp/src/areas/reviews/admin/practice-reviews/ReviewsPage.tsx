import { WorkflowIcon } from "lucide-react";
import type { ReactNode } from "react";
import { ReviewListRefresh } from "./ReviewListRefresh";

import type { ItemRef, ReviewSummary } from "@/api/types.gen";
import type { FacetSource } from "@/areas/reviews/admin/practice-reviews/facet-source";
import {
	ReviewDayTable,
	ReviewDayTableSkeleton,
} from "@/areas/reviews/practice-trace/ReviewDayTable";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { ITEM_KIND, itemName } from "@/lib/item-kinds";
import { formatNumber } from "@/lib/numbers";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { REQUEST_BLOCKED, type RowReviewRequest } from "./RequestReviewAction";
import type { PracticeFacetOption } from "./ResultFilters";
import { clearedScope } from "./review-scope";
import { REVIEW_PAGE_SIZE, searchesResults, type ReviewsSearch } from "./review-search";
import {
	clearedReviewFacets,
	clearedReviewFilters,
	hasReviewFilter,
	ReviewFilters,
} from "./ReviewFilters";
import type { ScopeRecordFilter } from "./ReviewScopeFilters";
import { REVIEW_SUMMARY_COLUMNS, ReviewSummaryRow, reviewListedDate } from "./ReviewSummaryRow";

export interface ReviewRequestActions {
	canRequest: (item: ItemRef) => boolean;
	onRequest: (itemId: string) => void;
	isRequesting: (itemId: string) => boolean;
}

export function rowReviewRequest(
	actions: ReviewRequestActions,
	item: ItemRef,
	activeItems: ReadonlySet<string>,
): RowReviewRequest {
	const work = itemName(item);
	if (!actions.canRequest(item)) {
		return {
			work,
			blocked:
				item.kind === ITEM_KIND.repository ? REQUEST_BLOCKED.repository : REQUEST_BLOCKED.kind,
		};
	}
	return {
		work,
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
	workspaceSlug?: string;
	search: ReviewsSearch;
	onSearchChange: (patch: Partial<ReviewsSearch>) => void;
	reviews: PagedListState<ReviewSummary>;
	requestReview?: ReviewRequestActions;
	onReviewRepository?: () => void;
	/**
	 * The answer to the last ask from a row, drawn by the route: why it started nothing, or the way to
	 * the review it created, which the filtered list may not show.
	 */
	requestOutcome?: ReactNode;
	feedbackLink?: ReactNode;
	record?: ScopeRecordFilter;
	groups: FacetSource;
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
	onReviewRepository,
	requestOutcome,
	feedbackLink,
	record,
	groups,
	practices,
	openReviewId,
}: ReviewsPageProps) {
	const rows = reviews.status === "ready" ? reviews.rows : [];
	const activeItems = activeItemsOf(rows);
	const hasFilter = hasReviewFilter(search);
	const reset = () => onSearchChange(clearedReviewFilters());
	const label = listLabel(search.order);
	let results: ReactNode;
	if (reviews.status === "error") {
		results = (
			<QueryErrorAlert
				error={reviews.error}
				title="We could not load reviews"
				pending={reviews.pending}
				onRetry={reviews.onRetry}
			/>
		);
	} else if (reviews.status === "loading") {
		results = (
			<ReviewDayTableSkeleton
				aria-label={label}
				timeLabel={TIME_LABEL}
				columns={REVIEW_SUMMARY_COLUMNS}
				rows={REVIEW_PAGE_SIZE}
			/>
		);
	} else {
		results = (
			<>
				<ReviewListRefresh failure={reviews.refreshFailure} noun="reviews" />
				<ReviewDayTable
					aria-label={label}
					timeLabel={TIME_LABEL}
					columns={REVIEW_SUMMARY_COLUMNS}
					reviews={rows}
					dateOf={reviewListedDate}
					reviewKey={(review) => review.id}
					loadingMore={reviews.isLoadingMore ? LOADING_MORE_ROWS : undefined}
					renderRow={(review) => (
						<ReviewSummaryRow
							review={review}
							workspaceSlug={workspaceSlug}
							open={review.id === openReviewId}
							request={requestReview && rowReviewRequest(requestReview, review.item, activeItems)}
						/>
					)}
					empty={
						<EmptyState
							variant="plain"
							icon={<WorkflowIcon />}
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
				{rows.length > 0 && <LoadMore {...reviews} items="more reviews" />}
			</>
		);
	}

	return (
		<section aria-label="Practice reviews" className="space-y-4">
			{onReviewRepository && (
				<div className="flex justify-end">
					<Button type="button" variant="outline" size="sm" onClick={onReviewRepository}>
						Review repository
					</Button>
				</div>
			)}
			<ReviewFilters
				withResultFilters={workspaceSlug !== undefined}
				record={record}
				search={search}
				onPatch={onSearchChange}
				onReset={() => onSearchChange(clearedReviewFacets())}
				onClearScope={() => onSearchChange(clearedScope())}
				groups={groups}
				practices={practices}
				total={reviews.status === "ready" ? reviews.total : undefined}
			/>
			{feedbackLink !== undefined && (
				<div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm">
					{reviews.status === "ready" && reviews.total !== undefined && (
						<span className="text-muted-foreground">
							{formatNumber(reviews.total)} {reviews.total === 1 ? "review" : "reviews"}
						</span>
					)}
					{feedbackLink}
				</div>
			)}
			{searchesResults(search) && (
				<p className="text-sm text-muted-foreground">
					Reviews of personal work are private and are excluded from this search.
				</p>
			)}
			{requestOutcome}
			{results}
		</section>
	);
}
