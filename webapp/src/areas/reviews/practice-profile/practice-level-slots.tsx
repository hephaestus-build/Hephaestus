import { ReviewFeedSkeleton } from "@/areas/reviews/profile/ReviewFeed";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";

import { shownObservations } from "./observation-filter";
import {
	ALL_TIME,
	REVIEW_TIMEFRAME_OPTIONS,
	type ReviewTimeframe,
	reviewRangeStart,
} from "./practice-profile-search";
import {
	observationCount,
	PracticeObservations,
	type PracticeObservationsProps,
	practiceReviews,
} from "./PracticeObservations";

/**
 * The practice level's Observations tab, which the level takes as a slot: the history, its count
 * and its placeholder. The count is what the history shows, its filters and the timeframe applied,
 * and only once every page is loaded: paged results cannot supply an exact count.
 */
export function practiceObservationsTab(props: PracticeObservationsProps) {
	const { practice, feed, filter, selected, skeletonRows } = props;
	return {
		content: <PracticeObservations {...props} />,
		count:
			feed.status === "ready" && !feed.hasMore
				? observationCount(
						shownObservations(
							practiceReviews(feed, practice),
							filter,
							selected?.status === "ready" ? selected.result : undefined,
						),
					)
				: undefined,
		skeleton: <ReviewFeedSkeleton rows={skeletonRows} />,
		asked: filter.observationId !== undefined,
	};
}

/**
 * The practice level's timeframe: the span it shows, which narrows its Feedback tab's cards and its
 * Observations tab alike, as the reviews list's timeframe narrows its list. `now` is the caller's
 * clock (`useNow`), so the span moves with it.
 */
export function practiceTimeframe(
	now: number,
	since: ReviewTimeframe | undefined,
	onChange: (since: ReviewTimeframe | undefined) => void,
) {
	return {
		control: (
			<FilterToggle
				label="Timeframe"
				options={REVIEW_TIMEFRAME_OPTIONS}
				value={since ?? ALL_TIME}
				onChange={(next) => onChange(next === ALL_TIME ? undefined : next)}
			/>
		),
		since: since === undefined ? undefined : reviewRangeStart(now, since),
		onShowAllTime: () => onChange(undefined),
	};
}
