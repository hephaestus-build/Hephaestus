import { type ReactNode, useId } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { PracticeStanding, ProfileReview, CheckList } from "@/api/types.gen";
import { REVIEW_FILTER_MAX_LENGTH } from "@/areas/reviews/runs/trace/trace-format";
import { ReviewFeed } from "@/areas/reviews/checks/history/ReviewFeed";
import type { ReviewEntry, ReviewFeedState } from "@/areas/reviews/checks/history/reviews";
import { ReviewTimeline } from "@/areas/reviews/checks/history/ReviewTimeline";
import { AppliedFacetPills, listFacet } from "@/areas/reviews/vocabulary/AppliedFacetPills";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { statusFacetOptions } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { SearchInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";
import { nonEmpty } from "@/lib/search-params";
import { hasText } from "@/lib/text";

import {
	carriesCheck,
	changedCheckFilter,
	hasCheckFilter,
	hasOwnCheckFilter,
	type CheckFilter,
	openOnArrival,
	type SelectedCheckState,
	shownChecks,
} from "./check-filter";
import { requestedReviewNote } from "./requested-review-note";

export interface PracticeChecksProps {
	/**
	 * The practice, as the standings carry it. Absent for a practice with no standing, where only
	 * the check a link asked for shows.
	 */
	practice?: PracticeStanding;
	/** The reviews of the practice's group, page by page; the history keeps the practice's own. */
	feed: ReviewFeedState;
	/** The filter over the history, from the route's search; see `check-filter.ts`. */
	filter: CheckFilter;
	/** Writes the filter; without it the history shows no filter bar. */
	onFilterChange?: (filter: CheckFilter) => void;
	/** The check a link asked for, read on its own while its review's page may not be loaded. */
	selected?: SelectedCheckState;
	/** Route-owned, lazy detail for one check. */
	renderCheck?: (result: CheckList) => ReactNode;
	/** How many rows the history draws while its first page loads. */
	skeletonRows: number;
}

/** The loaded reviews narrowed to the practice's checks; a review left with none drops out. */
export function practiceReviews(
	feed: ReviewFeedState,
	practice: PracticeStanding | undefined,
): ProfileReview[] {
	if (feed.status !== "ready" || practice === undefined) {
		return [];
	}
	return feed.reviews
		.map((review) => ({
			...review,
			checks: review.checks.filter((result) => result.practiceSlug === practice.slug),
		}))
		.filter((review) => review.checks.length > 0);
}

export function checkCount(reviews: readonly ReviewEntry[]): number {
	return reviews.reduce((count, review) => count + review.checks.length, 0);
}

/**
 * The practice level's Checks tab: what a requested review found, then the practice's
 * checks in one history.
 */
export function PracticeChecks({
	practice,
	feed,
	filter,
	onFilterChange,
	selected,
	renderCheck,
	skeletonRows,
}: PracticeChecksProps) {
	const reviews = practiceReviews(feed, practice);
	const requestedNote = practice ? requestedReviewNote(practice, reviews) : undefined;
	return (
		<div className="flex min-w-0 flex-col gap-4">
			{hasText(requestedNote) && <p className="max-w-2xl text-sm">{requestedNote}</p>}
			<CheckHistory
				feed={feed}
				reviews={reviews}
				filter={filter}
				onFilterChange={onFilterChange}
				selected={selected}
				renderCheck={renderCheck}
				skeletonRows={skeletonRows}
			/>
		</div>
	);
}

function checksShownText(count: number): string {
	return `${formatNumber(count)} ${count === 1 ? "check" : "checks"} shown.`;
}

function emptyDescriptionOf(filtered: boolean, ownFiltered: boolean): string {
	if (ownFiltered) {
		return "Clear the filters to see all checks in this timeframe.";
	}
	if (filtered) {
		return "Choose a longer timeframe to see earlier checks.";
	}
	return "They appear after Hephaestus reviews your work.";
}

const OUTCOME_OPTIONS = statusFacetOptions(OUTCOME_DEFS);

/**
 * The practice's checks in one history, narrowed by the filter bar over it. A link to one
 * check sets the filter to its work and opens that check; when its review's page is not
 * loaded yet, the check joins the history in its place by time, read on its own. Which row
 * opens on arrival is `openOnArrival`'s rule, and only its.
 */
function CheckHistory({
	feed,
	reviews,
	filter,
	onFilterChange,
	selected,
	renderCheck,
	skeletonRows,
}: {
	feed: ReviewFeedState;
	reviews: ProfileReview[];
	filter: CheckFilter;
	onFilterChange?: (filter: CheckFilter) => void;
	selected?: SelectedCheckState;
	renderCheck?: (result: CheckList) => ReactNode;
	skeletonRows: number;
}) {
	const queryId = useId();
	const asked = filter.checkId;
	const askedLoaded = asked !== undefined && carriesCheck(reviews, asked);
	// The asked check is read on its own only while no loaded page carries it.
	const pending = asked !== undefined && !askedLoaded ? selected : undefined;
	const shown = shownChecks(
		reviews,
		filter,
		pending?.status === "ready" ? pending.result : undefined,
	);
	const openId = openOnArrival(shown, asked);
	const filtered = hasCheckFilter(filter) || asked !== undefined;
	// Clear and its twin in the empty state let go of the tab's own filters only; the timeframe has
	// its own control in the tab row.
	const ownFiltered = hasOwnCheckFilter(filter) || asked !== undefined;
	const clearOwn = () => onFilterChange?.({ since: filter.since });
	const askedAlone = pending?.status === "ready" && feed.status !== "ready" && shown.length > 0;
	const undecided =
		pending !== undefined &&
		pending.status !== "ready" &&
		feed.status === "ready" &&
		!feed.hasMore &&
		shown.length === 0;
	// The Outcome facet of a review's table, as a chip: the same control on both levels.
	const outcomeFacet = listFacet("Outcome", OUTCOME_OPTIONS, filter.outcome, (values) =>
		onFilterChange?.(changedCheckFilter(filter, { outcome: nonEmpty(values) })),
	);
	const showBar =
		onFilterChange !== undefined && (filtered || (feed.status === "ready" && reviews.length > 0));
	return (
		<>
			{showBar && (
				<>
					<FilterToolbar hasFilter={ownFiltered} onReset={clearOwn}>
						<Label htmlFor={queryId} className="sr-only">
							Search checks
						</Label>
						<SearchInput
							id={queryId}
							variant="soft"
							className="w-72 max-w-full"
							value={filter.query ?? ""}
							maxLength={REVIEW_FILTER_MAX_LENGTH}
							placeholder="Search words or work, such as #15"
							onChange={(event) =>
								onFilterChange(
									changedCheckFilter(filter, {
										query: event.target.value === "" ? undefined : event.target.value,
									}),
								)
							}
						/>
						{outcomeFacet.control}
					</FilterToolbar>
					<AppliedFacetPills pills={outcomeFacet.pills} />
				</>
			)}
			{/* The tab's own number shows the count; a screen reader still hears it change. */}
			<p role="status" aria-live="polite" className="sr-only">
				{filtered && feed.status === "ready" && !feed.hasMore
					? checksShownText(checkCount(shown))
					: ""}
			</p>
			{pending?.status === "loading" && (
				<LoadingRegion label="Loading the check you opened…">
					<div className="flex flex-col gap-2">
						<Skeleton className="h-16 w-full" />
					</div>
				</LoadingRegion>
			)}
			{pending?.status === "error" && (
				<QueryErrorAlert
					error={pending.error}
					title="We could not load this check"
					pending={pending.pending}
					onRetry={pending.onRetry}
				/>
			)}
			{pending?.status === "elsewhere" && (
				<p className="text-sm">
					This check does not belong to this practice. Open it from its review.
				</p>
			)}
			{/* The check a link asked for, read on its own, stands while the rest of the history
			    still loads or failed: the feed's own placeholder or error follows it. */}
			{askedAlone && (
				<ReviewTimeline
					reviews={shown}
					renderCheck={renderCheck}
					showPracticeName={false}
					openOnArrival={(result) => result.id === openId}
					selectedCheckId={asked}
					marksSearchMatches={hasText(filter.query)}
				/>
			)}
			{/* While the asked check is still on its way, or could not be read, an empty history
			    proves nothing about the filter: no "No checks match" beside it. */}
			{!undecided && (
				<ReviewFeed
					feed={feed}
					reviews={shown}
					skeletonRows={skeletonRows}
					renderCheck={renderCheck}
					showPracticeName={false}
					openOnArrival={(result) => result.id === openId}
					// The one a link asked for wears the accent's bar: the current selection. So does every
					// check the search found.
					selectedCheckId={asked}
					marksSearchMatches={hasText(filter.query)}
					emptyTitle={filtered ? "No checks match your filters" : "No checks yet"}
					emptyDescription={emptyDescriptionOf(filtered, ownFiltered)}
					emptyAction={
						filtered && onFilterChange !== undefined ? (
							<Button
								variant="outline"
								size="sm"
								onClick={
									ownFiltered
										? clearOwn
										: () => onFilterChange(changedCheckFilter(filter, { since: undefined }))
								}
							>
								{ownFiltered ? "Clear filters" : "Show all time"}
							</Button>
						) : undefined
					}
				/>
			)}
		</>
	);
}
