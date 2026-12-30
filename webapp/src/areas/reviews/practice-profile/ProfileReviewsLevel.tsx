import { XIcon } from "lucide-react";
import { type ReactNode, useState } from "react";
import { levelInfo } from "@/components/patterns/details/drawer/level-info";
import { isVisibleReference } from "@/lib/item-reference";

import type { ItemRef, ProfileReview, WorkOption } from "@/api/types.gen";
import {
	ReviewSelectionBar,
	type ReviewSelectionName,
} from "@/areas/reviews/admin/practice-reviews/ReviewSelectionBar";
import {
	type ReviewSortItem,
	ReviewSortSelect,
} from "@/areas/reviews/admin/practice-reviews/ReviewSortSelect";
import { AppliedFacetPills, listFacet } from "@/areas/reviews/vocabulary/AppliedFacetPills";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import type { FacetOption } from "@/components/patterns/results/FacetMultiSelect";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { ResultCount } from "@/components/patterns/results/ResultCount";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { statusFacetOptions } from "@/components/patterns/status/status-def";
import { REVIEWS_OF_YOUR_WORK } from "@/components/practice-vocabulary/practice-profile-address";
import {
	OWN_REVIEW_STATUS_DEFS,
	type ReviewStatus,
} from "@/components/practice-vocabulary/review-status-defs";
import { WorkTypeLabel } from "@/components/practice-vocabulary/WorkTypeLabel";
import { Button } from "@/components/ui/button";
import { DrawerBody } from "@/components/ui/drawer";
import { refText } from "@/integrations/items/sentence";
import { workKindFilterLabel } from "@/lib/item-kinds";
import { useWorkOptions } from "@/lib/work-options";

import type { PanelState } from "@/lib/panel-state";
import { nonEmpty } from "@/lib/search-params";
import { hasText } from "@/lib/text";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import {
	ALL_TIME,
	LISTED_REVIEW_STATUSES,
	PROFILE_REVIEWS_PAGE_SIZE,
	REVIEW_TIMEFRAME_OPTIONS,
	type ReviewOrder,
	type ReviewTimeframe,
} from "./practice-profile-search";
import { ReviewsTable, ReviewsTableSkeleton } from "./ReviewsTable";

/** The statuses the list can hold, as the developer's own review surfaces name them, with their icons. */
const STATUS_OPTIONS = statusFacetOptions(OWN_REVIEW_STATUS_DEFS).filter((option) =>
	LISTED_REVIEW_STATUSES.includes(option.value),
);

const NEWEST = "NEWEST";

const ORDER_ITEMS: readonly [ReviewSortItem<string>, ...ReviewSortItem<string>[]] = [
	{ value: NEWEST, label: "Newest first" },
	{ value: "OLDEST", label: "Oldest first" },
];

function kindOptions(
	options: readonly WorkOption[],
	reviews: readonly ProfileReview[],
	chosen: readonly string[] | undefined,
): FacetOption[] {
	const kinds = new Set([
		...options.map((option) => option.kind),
		...reviews.flatMap(({ review }) => {
			const { reference } = review.item;
			return isVisibleReference(reference) ? [reference.kind] : [];
		}),
		...(chosen ?? []),
	]);
	return [...kinds].map((kind) => {
		const label = workKindFilterLabel(kind, options);
		return { value: kind, label, content: <WorkTypeLabel itemKind={kind} label={label} /> };
	});
}

/**
 * The tracked work's name for the tracking bar: its own once a row or a Track press showed it; a
 * placeholder only while the list is still loading; otherwise the bar's general words, since no read
 * of the name is under way that a placeholder could wait for.
 */
function trackedName(item: ItemRef | undefined, loading: boolean): ReviewSelectionName {
	if (item !== undefined) {
		return { status: "ready", name: refText(item.reference, "placed"), reference: item.reference };
	}
	return loading ? { status: "loading" } : { status: "ready", name: "a piece of work" };
}

export type ProfileReviewListState = PanelState<{ reviews: ProfileReview[] } & MorePages>;

export interface ProfileReviewsLevelProps {
	nested?: boolean;
	path: LevelPath;
	feed: ProfileReviewListState;
	onOpenReview: (reviewId: string) => void;
	/** The review whose level is open over this one. */
	openReviewId?: string;
	/** The kinds of work the list is narrowed to, or `undefined` for every kind. */
	kind?: string[];
	onKindChange: (kinds: string[] | undefined) => void;
	/** How far back the list reaches, or `undefined` for every review. */
	since?: ReviewTimeframe;
	onSinceChange: (since: ReviewTimeframe | undefined) => void;
	/** The statuses the list is narrowed to, or `undefined` for every status. */
	status?: ReviewStatus[];
	onStatusChange?: (statuses: ReviewStatus[] | undefined) => void;
	/** Oldest first, or `undefined` for newest first. */
	order?: ReviewOrder;
	onOrderChange?: (order: ReviewOrder | undefined) => void;
	/** How many reviews the filters keep, from the server; absent until the first page is in. */
	total?: number;
	/** The work whose reviews the list is narrowed to, by its id: a row's Track sets it. */
	trackedItemId?: string;
	onTrack?: (item: ItemRef | undefined) => void;
	onReviewNow?: (itemId: string) => void;
	requesting?: string;
	/**
	 * The way to the review a row's ask created, drawn by the route. The list shows a review only
	 * once it records something, so the new one may not be a row yet.
	 */
	requestOutcome?: ReactNode;
}

/**
 * The reviews that recorded something about the reader's own work, newest first, as a level over
 * the practice profile. The server lists a review once it records something about the reader, so
 * one still running may not be here yet.
 */
export function ProfileReviewsLevel({
	nested,
	path,
	feed,
	onOpenReview,
	openReviewId,
	kind,
	onKindChange,
	since,
	onSinceChange,
	status,
	onStatusChange,
	order,
	onOrderChange,
	total,
	trackedItemId,
	onTrack,
	onReviewNow,
	requesting,
	requestOutcome,
}: ProfileReviewsLevelProps) {
	const reviews = feed.status === "ready" ? feed.reviews : [];
	const filtered =
		kind !== undefined || since !== undefined || status !== undefined || hasText(trackedItemId);
	// The admin Reviews tab's facets, as chips: the control and its pills on a phone, from one place.
	const kindFacet = listFacet(
		"Work",
		kindOptions(useWorkOptions(), reviews, kind),
		kind,
		(values) => onKindChange(nonEmpty(values)),
	);
	const statusFacet = listFacet("Status", STATUS_OPTIONS, status, (values) =>
		onStatusChange?.(nonEmpty(values)),
	);
	// The tracked work's name, from its rows: every row of the narrowed list is that work. Kept once
	// seen, so a filter that leaves none of its reviews does not turn the name back into a load.
	const rowItem = reviews.find((entry) => entry.review.item.id === trackedItemId)?.review.item;
	const [seenItem, setSeenItem] = useState<ItemRef>();
	if (rowItem !== undefined && rowItem !== seenItem) {
		setSeenItem(rowItem);
	}
	const trackedItem =
		rowItem ?? (feed.status === "ready" && seenItem?.id === trackedItemId ? seenItem : undefined);

	let body: ReactNode;
	switch (feed.status) {
		case "error": {
			body = (
				<QueryErrorAlert
					error={feed.error}
					title="We could not load reviews of your work"
					pending={feed.pending}
					onRetry={feed.onRetry}
				/>
			);
			break;
		}
		case "loading": {
			body = <ReviewsTableSkeleton rows={PROFILE_REVIEWS_PAGE_SIZE} />;
			break;
		}
		case "ready": {
			body = (
				<>
					<ReviewsTable
						reviews={feed.reviews}
						// Oldest first, the top row is not the latest review either.
						filtered={filtered || order !== undefined}
						onOpenReview={onOpenReview}
						openReviewId={openReviewId}
						onReviewNow={onReviewNow}
						requesting={requesting}
						isLoadingMore={feed.isLoadingMore}
						trackedItemId={trackedItemId}
						onTrack={
							onTrack &&
							((item) => {
								if (item !== undefined) {
									setSeenItem(item);
								}
								onTrack(item);
							})
						}
					/>
					{/* The table draws the next page's placeholder rows itself, in its own columns. */}
					<LoadMore {...feed} items="earlier reviews" />
				</>
			);
			break;
		}
	}

	const reviewsLead = "Reviews appear here as soon as they record an observation about your work.";
	const reviewsLine = `${
		order === "OLDEST" ? "Oldest first" : "Newest first"
	}. You can open observations while a review is still running.`;

	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current="Reviews"
				title={REVIEWS_OF_YOUR_WORK}
				info={levelInfo({
					label: "About these reviews",
					lead: reviewsLead,
					content: <p>{reviewsLine}</p>,
				})}
			/>
			<DrawerBody className="flex flex-col gap-3 pt-2">
				{/* The filters follow the admin Reviews tab, with the timeframe control from Workspace practices. */}
				<div role="group" aria-label="Filters" className="space-y-2">
					{/* The first row holds only what is always there: the facets and the sort on the left,
					    the timeframe on the right. What a filter adds (the tracked work, Reset) and the count
					    sit in the row below, so the timeframe never moves. */}
					<div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
						<div className="flex min-w-0 flex-wrap items-center gap-2">
							{kindFacet.control}
							{onStatusChange !== undefined && statusFacet.control}
							{onOrderChange !== undefined && (
								<ReviewSortSelect
									items={ORDER_ITEMS}
									value={order ?? NEWEST}
									onChange={(next) => onOrderChange(next === "OLDEST" ? "OLDEST" : undefined)}
								/>
							)}
						</div>
						<FilterToggle
							label="Timeframe"
							options={REVIEW_TIMEFRAME_OPTIONS}
							value={since ?? ALL_TIME}
							onChange={(next) => onSinceChange(next === ALL_TIME ? undefined : next)}
						/>
					</div>
					<div className="flex flex-wrap items-center gap-2">
						{hasText(trackedItemId) && onTrack !== undefined && (
							// The admin lists' tracking bar: what the list is narrowed to, and one press to stop.
							<ReviewSelectionBar
								kind="item"
								name={trackedName(trackedItem, feed.status === "loading")}
								onClear={() => onTrack(undefined)}
							/>
						)}
						{filtered && (
							<Button
								variant="ghost"
								size="sm"
								className="h-8"
								onClick={() => {
									onKindChange(undefined);
									onSinceChange(undefined);
									onStatusChange?.(undefined);
									onTrack?.(undefined);
								}}
							>
								Reset
								<XIcon aria-hidden data-icon="inline-end" />
							</Button>
						)}
						<ResultCount total={total} noun={["review", "reviews"]} hasFilter={filtered} />
					</div>
					<div className="flex flex-wrap gap-2 empty:hidden">
						<AppliedFacetPills pills={[...kindFacet.pills, ...statusFacet.pills]} />
					</div>
				</div>
				{requestOutcome}
				{body}
			</DrawerBody>
		</>
	);
}
