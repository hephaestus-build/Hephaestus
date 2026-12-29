import { useQuery } from "@tanstack/react-query";
import { useState } from "react";

import {
	getMentoringActivityOptions,
	getPeriodUsageOptions,
} from "@/api/@tanstack/react-query.gen";
import type { MentoringActivity, PeriodUsage, ReviewOverview } from "@/api/types.gen";
import type { OverviewPeriod, PeriodState } from "@/areas/reviews/admin/overview/overview-period";
import { alignReviewDates, runTimeline } from "@/areas/reviews/admin/overview/review-timeline";
import { rangeScope } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import {
	ALL_TIME,
	REVIEW_RANGE_DEFS,
	type ReviewRange,
	reviewRangeStart,
	UTC_DAY_MS,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import {
	usePracticeReviewOverview,
	usePreviousReviewPeriod,
} from "@/areas/reviews/hooks/use-practice-review-overview";
import { useNow } from "@/hooks/use-now";
import { panelState, queryLoadState } from "@/lib/panel-state";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

/**
 * The reviews, mentoring and AI usage of a period and of the one before, for the Overview and its
 * Activity page. While another range loads, the whole view of the range before stays, so that no
 * figure of one range stands under the name or on the axis of another.
 */
export function useOverviewPeriod(
	workspaceSlug: string,
	range: ReviewRange,
	page: "summary" | "activity" = "summary",
) {
	const [shown, setShown] = useState(range);
	const chosen = usePeriodReads(workspaceSlug, range, page);
	const held = usePeriodReads(workspaceSlug, shown, page);
	if (shown === range) {
		return chosen;
	}
	if (chosen.settled) {
		setShown(range);
		return chosen;
	}
	return {
		...held,
		state: held.state.status === "ready" ? { ...held.state, updating: true } : held.state,
	};
}

function usePeriodReads(workspaceSlug: string, range: ReviewRange, page: "summary" | "activity") {
	const path = { workspaceSlug };
	const nowMs = useNow();
	const from = range === ALL_TIME ? undefined : reviewRangeStart(nowMs, range);
	const query = from === undefined ? { allTime: true } : { from };
	const before = from && {
		from: new Date(from.getTime() - REVIEW_RANGE_DEFS[range].days * UTC_DAY_MS),
		to: from,
	};
	// Keep the full week of a summary bar selectable by day. Longer ranges need wider intervals on a phone.
	const bucket = page === "activity" && range === "90d" ? "DAY" : undefined;
	const overview = usePracticeReviewOverview(workspaceSlug, from, true, bucket);
	const previous = usePreviousReviewPeriod(workspaceSlug, from, range, true, bucket);
	const usageRead = useQuery({
		...getPeriodUsageOptions({ path, query }),
		refetchInterval: BACKGROUND_POLL_MS,
	});
	const mentoringRead = useQuery({
		...getMentoringActivityOptions({ path, query }),
		refetchInterval: ({ state: { data } }) =>
			(data?.active.length ?? 0) > 0 ? 10_000 : BACKGROUND_POLL_MS,
	});
	const usageBefore = useQuery({
		...getPeriodUsageOptions({ path, query: before }),
		enabled: before !== undefined,
	});
	const mentoringBefore = useQuery({
		...getMentoringActivityOptions({ path, query: before }),
		enabled: before !== undefined,
	});
	const usage = usageRead.isError ? undefined : usageRead.data;
	const activity = mentoringRead.isError ? undefined : mentoringRead.data;

	const state: PeriodState =
		overview.status === "ready"
			? {
					status: "ready",
					period: currentPeriod(overview.overview, activity, usage, from),
					previous:
						previous.status === "ready" && before
							? previousPeriod(overview.overview, previous.period.overview, {
									activity: mentoringBefore.data,
									// Expired rows would make the earlier spend look smaller than it was.
									usage:
										usage?.partialHistory === false && usageBefore.data?.partialHistory === false
											? usageBefore.data
											: undefined,
								})
							: undefined,
					range,
					scope: {
						...(from && rangeScope(overview.overview.from, overview.overview.to.getTime() - 1)),
						liveOnly: true,
					},
					updating: overview.stale,
					mentoring: queryLoadState(mentoringRead),
					usage: queryLoadState(usageRead),
				}
			: overview;
	return {
		state,
		from,
		/** The reads on their own, for the parts of the page that do not belong to a period. */
		overview,
		previous,
		usage: queryLoadState(usageRead),
		mentoring: panelState(mentoringRead, (data) => ({ status: "ready" as const, activity: data })),
		settled:
			(overview.status === "error" || (overview.status === "ready" && !overview.stale)) &&
			!usageRead.isPending &&
			!mentoringRead.isPending,
	};
}

function currentPeriod(
	overview: ReviewOverview,
	activity: MentoringActivity | undefined,
	usage: PeriodUsage | undefined,
	from: Date | undefined,
): OverviewPeriod {
	return {
		// Over all time, a conversation can be older than the first review.
		overview: from
			? overview
			: alignReviewDates(overview, runTimeline(overview, activity, usage, {})),
		activity,
		usage,
	};
}

/** Only the days right before the shown ones can stand against them. */
function previousPeriod(
	current: ReviewOverview,
	overview: ReviewOverview,
	reads: Pick<OverviewPeriod, "activity" | "usage">,
): OverviewPeriod | undefined {
	return overview.to.getTime() === current.from.getTime() ? { overview, ...reads } : undefined;
}
