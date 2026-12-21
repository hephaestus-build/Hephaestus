import { SearchIcon, XIcon } from "lucide-react";
import { type ReactNode, useId } from "react";

import type { PracticeStanding, ProfileReview, ResultList } from "@/api/types.gen";
import {
	AppliedFacetPills,
	listFacet,
} from "@/areas/reviews/admin/practice-reviews/AppliedFacetPills";
import { REVIEW_FILTER_MAX_LENGTH } from "@/areas/reviews/practice-trace/trace-format";
import { ReviewFeed } from "@/areas/reviews/profile/ReviewFeed";
import type { ReviewEntry, ReviewFeedState } from "@/areas/reviews/profile/reviews";
import { ReviewTimeline } from "@/areas/reviews/profile/ReviewTimeline";
import { FilterToolbar } from "@/components/common/FilterToolbar";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { statusFacetOptions } from "@/components/common/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import {
	InputGroup,
	InputGroupAddon,
	InputGroupButton,
	InputGroupInput,
} from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";
import { nonEmpty } from "@/lib/search-params";
import { hasText } from "@/lib/text";

import {
	carriesObservation,
	changedObservationFilter,
	hasObservationFilter,
	hasOwnObservationFilter,
	type ObservationFilter,
	openOnArrival,
	type SelectedObservationState,
	shownObservations,
} from "./observation-filter";
import { requestedReviewNote } from "./requested-review-note";

export interface PracticeObservationsProps {
	/**
	 * The practice, as the standings carry it. Absent for a practice with no standing, where only
	 * the observation a link asked for shows.
	 */
	practice?: PracticeStanding;
	/** The reviews of the practice's group, page by page; the history keeps the practice's own. */
	feed: ReviewFeedState;
	/** The filter over the history, from the route's search; see `observation-filter.ts`. */
	filter: ObservationFilter;
	/** Writes the filter; without it the history shows no filter bar. */
	onFilterChange?: (filter: ObservationFilter) => void;
	/** The observation a link asked for, read on its own while its review's page may not be loaded. */
	selected?: SelectedObservationState;
	/** Route-owned, lazy detail for one observation. */
	renderObservation?: (result: ResultList) => ReactNode;
	/** How many rows the history draws while its first page loads. */
	skeletonRows: number;
}

/** The loaded reviews narrowed to the practice's observations; a review left with none drops out. */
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
			results: review.results.filter((result) => result.practiceSlug === practice.slug),
		}))
		.filter((review) => review.results.length > 0);
}

export function observationCount(reviews: readonly ReviewEntry[]): number {
	return reviews.reduce((count, review) => count + review.results.length, 0);
}

/**
 * The practice level's Observations tab: what a requested review found, then the practice's
 * observations in one history.
 */
export function PracticeObservations({
	practice,
	feed,
	filter,
	onFilterChange,
	selected,
	renderObservation,
	skeletonRows,
}: PracticeObservationsProps) {
	const reviews = practiceReviews(feed, practice);
	const requestedNote = practice ? requestedReviewNote(practice, reviews) : undefined;
	return (
		<div className="flex min-w-0 flex-col gap-4">
			{hasText(requestedNote) && <p className="max-w-2xl text-sm">{requestedNote}</p>}
			<ObservationHistory
				feed={feed}
				reviews={reviews}
				filter={filter}
				onFilterChange={onFilterChange}
				selected={selected}
				renderObservation={renderObservation}
				skeletonRows={skeletonRows}
			/>
		</div>
	);
}

function observationsShownText(count: number): string {
	return `${formatNumber(count)} ${count === 1 ? "observation" : "observations"} shown.`;
}

function emptyDescriptionOf(filtered: boolean, ownFiltered: boolean): string {
	if (ownFiltered) {
		return "Clear the filters to see every observation of this practice in this timeframe.";
	}
	if (filtered) {
		return "None falls in this timeframe. Choose a longer one to see earlier observations.";
	}
	return "They appear after Hephaestus reviews your work.";
}

const OUTCOME_OPTIONS = statusFacetOptions(OUTCOME_DEFS);

/**
 * The practice's observations in one history, narrowed by the filter bar over it. A link to one
 * observation sets the filter to its work and opens that observation; when its review's page is not
 * loaded yet, the observation joins the history in its place by time, read on its own. Which row
 * opens on arrival is `openOnArrival`'s rule, and only its.
 */
function ObservationHistory({
	feed,
	reviews,
	filter,
	onFilterChange,
	selected,
	renderObservation,
	skeletonRows,
}: {
	feed: ReviewFeedState;
	reviews: ProfileReview[];
	filter: ObservationFilter;
	onFilterChange?: (filter: ObservationFilter) => void;
	selected?: SelectedObservationState;
	renderObservation?: (result: ResultList) => ReactNode;
	skeletonRows: number;
}) {
	const queryId = useId();
	const asked = filter.observationId;
	const askedLoaded = asked !== undefined && carriesObservation(reviews, asked);
	// The asked observation is read on its own only while no loaded page carries it.
	const pending = asked !== undefined && !askedLoaded ? selected : undefined;
	const shown = shownObservations(
		reviews,
		filter,
		pending?.status === "ready" ? pending.result : undefined,
	);
	const openId = openOnArrival(shown, asked);
	const filtered = hasObservationFilter(filter) || asked !== undefined;
	// Reset and its clear-the-filters twin let go of the tab's own filters only; the timeframe has
	// its own control in the tab row.
	const ownFiltered = hasOwnObservationFilter(filter) || asked !== undefined;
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
		onFilterChange?.(changedObservationFilter(filter, { outcome: nonEmpty(values) })),
	);
	const showBar =
		onFilterChange !== undefined && (filtered || (feed.status === "ready" && reviews.length > 0));
	return (
		<>
			{showBar && (
				<>
					<FilterToolbar hasFilter={ownFiltered} onReset={clearOwn}>
						{/* The search field of a filter's popover, as the reviews lists' chips open it: a
						    magnifier in a soft gray field. The browser's own clear button is tinted by the
						    platform; this one is the foreground, as every other control's icon is. */}
						<Label htmlFor={queryId} className="sr-only">
							Search observations
						</Label>
						<InputGroup variant="soft" className="w-72 max-w-full">
							<InputGroupAddon>
								<SearchIcon className="size-4 shrink-0 opacity-50" aria-hidden />
							</InputGroupAddon>
							<InputGroupInput
								id={queryId}
								type="search"
								value={filter.query ?? ""}
								maxLength={REVIEW_FILTER_MAX_LENGTH}
								placeholder="Search words or work, such as #15"
								className="[&::-webkit-search-cancel-button]:appearance-none"
								onChange={(event) =>
									onFilterChange(
										changedObservationFilter(filter, {
											query: event.target.value === "" ? undefined : event.target.value,
										}),
									)
								}
							/>
							{hasText(filter.query) && (
								<InputGroupAddon align="inline-end">
									<InputGroupButton
										size="icon-xs"
										aria-label="Clear search"
										onClick={() =>
											onFilterChange(changedObservationFilter(filter, { query: undefined }))
										}
									>
										<XIcon aria-hidden />
									</InputGroupButton>
								</InputGroupAddon>
							)}
						</InputGroup>
						{outcomeFacet.control}
					</FilterToolbar>
					<AppliedFacetPills pills={outcomeFacet.pills} />
				</>
			)}
			{/* The tab's own number shows the count; a screen reader still hears it change. */}
			<p role="status" aria-live="polite" className="sr-only">
				{filtered && feed.status === "ready" && !feed.hasMore
					? observationsShownText(observationCount(shown))
					: ""}
			</p>
			{pending?.status === "loading" && (
				<div aria-busy="true" className="flex flex-col gap-2">
					<span className="sr-only">Loading the observation you opened…</span>
					<Skeleton className="h-16 w-full" />
				</div>
			)}
			{pending?.status === "error" && (
				<QueryErrorAlert
					error={pending.error}
					title="We could not load this observation"
					pending={pending.pending}
					onRetry={pending.onRetry}
				/>
			)}
			{pending?.status === "elsewhere" && (
				<p className="text-sm">
					This observation does not belong to this practice. Open it from its review.
				</p>
			)}
			{/* The observation a link asked for, read on its own, stands while the rest of the history
			    still loads or failed: the feed's own placeholder or error follows it. */}
			{askedAlone && (
				<ReviewTimeline
					reviews={shown}
					renderObservation={renderObservation}
					showPracticeName={false}
					openOnArrival={(result) => result.id === openId}
					selectedResultId={asked}
					marksSearchMatches={hasText(filter.query)}
				/>
			)}
			{/* While the asked observation is still on its way, or could not be read, an empty history
			    proves nothing about the filter: no "No observations match" beside it. */}
			{!undecided && (
				<ReviewFeed
					feed={feed}
					reviews={shown}
					skeletonRows={skeletonRows}
					renderObservation={renderObservation}
					showPracticeName={false}
					openOnArrival={(result) => result.id === openId}
					// The one a link asked for wears the accent's bar: the current selection. So does every
					// observation the search found.
					selectedResultId={asked}
					marksSearchMatches={hasText(filter.query)}
					emptyTitle={filtered ? "No observations match your filters" : "No observations yet"}
					emptyDescription={emptyDescriptionOf(filtered, ownFiltered)}
					emptyAction={
						filtered && onFilterChange !== undefined ? (
							<Button
								variant="outline"
								size="sm"
								onClick={
									ownFiltered
										? clearOwn
										: () => onFilterChange(changedObservationFilter(filter, { since: undefined }))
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
