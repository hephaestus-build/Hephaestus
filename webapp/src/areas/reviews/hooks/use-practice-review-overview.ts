import { type UseQueryResult, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef } from "react";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

import {
	countReviewFeedbackByLocationOptions,
	countReviewFeedbackByReasonOptions,
	getReviewOverviewOptions,
	getReviewQueueOptions,
	getReviewTimingOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ReasonCount, ReviewOverview } from "@/api/types.gen";
import { DELIVERED_STATES } from "@/areas/reviews/admin/practice-reviews/delivery-breakdown";
import type {
	DeliveredByLocationState,
	WithheldByReasonState,
} from "@/areas/reviews/admin/practice-reviews/DeliveryBreakdownCard";
import type { OutcomeScope } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { QUEUE_POLL_MS, queueActive } from "@/areas/reviews/admin/practice-reviews/review-queue";
import {
	REVIEW_RANGE_DEFS,
	type ReviewRange,
	UTC_DAY_MS,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import type {
	PreviousReviewPeriodState,
	ReviewOverviewState,
} from "@/areas/reviews/admin/practice-reviews/review-states";
import type { ReviewQueueState } from "@/areas/reviews/admin/practice-reviews/ReviewQueueNow";
import type { ReviewTimingState } from "@/areas/reviews/admin/practice-reviews/ReviewTimeCard";
import { utcDayWindow } from "@/lib/date-range-search";
import { combinePanelStates, panelState, queryLoadState } from "@/lib/panel-state";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";

/**
 * What the reviews did from `from` until now, in whole UTC days, or since the workspace's first
 * review where `from` is absent, for all time; re-read while a review in it is still queued or
 * running. While another range loads, the previous range's figures stand in, marked stale.
 */
export function usePracticeReviewOverview(
	workspaceSlug: string,
	from: Date | undefined,
	liveOnly?: true,
	bucket?: "DAY",
): ReviewOverviewState {
	const query = useQuery({
		...getReviewOverviewOptions({
			path: { workspaceSlug },
			query: { ...rangeQuery(from), liveOnly, bucket },
		}),
		placeholderData: keepSameSubject({ workspaceSlug }),
		refetchInterval: ({ state: { data } }) =>
			data !== undefined && reviewsActive(data)
				? ACTIVE_REVIEW_POLL_MS
				: Boolean(liveOnly) && BACKGROUND_POLL_MS,
	});
	return panelState(query, (overview) => ({
		status: "ready" as const,
		overview,
		stale: query.isPlaceholderData,
	}));
}

/** A range from `from` on, or all time where it is absent: the server then starts at the first review. */
function rangeQuery(from: Date | undefined): { from: Date } | { allTime: true } {
	return from === undefined ? { allTime: true } : { from };
}

/**
 * How long the reviews from `from` until now took, or over all time where it is absent, re-read with the overview while a review
 * in the range is queued or running, since a review still waiting is one of its counts.
 */
export function usePracticeReviewTiming(
	workspaceSlug: string,
	from: Date | undefined,
	overview: ReviewOverviewState,
): ReviewTimingState {
	const query = useQuery({
		...getReviewTimingOptions({ path: { workspaceSlug }, query: rangeQuery(from) }),
		placeholderData: keepSameSubject({ workspaceSlug }),
		refetchInterval:
			overview.status === "ready" && reviewsActive(overview.overview)
				? ACTIVE_REVIEW_POLL_MS
				: false,
	});
	return panelState(query, (timing) => ({
		status: "ready" as const,
		timing,
		stale: query.isPlaceholderData,
	}));
}

/**
 * The queue as it stands now, re-read every ten seconds while something in it waits or runs, or
 * while the overview counts a review as queued or running, so a review requested while the queue
 * was empty shows up. Only while the overview is on screen, and, as every poll, not while the
 * browser tab is hidden: TanStack Query keeps `refetchIntervalInBackground` off.
 */
export function usePracticeReviewQueue(
	workspaceSlug: string,
	overview: ReviewOverviewState,
	profile?: true,
): ReviewQueueState {
	const overviewActive = overview.status === "ready" && reviewsActive(overview.overview);
	const query = useQuery({
		...getReviewQueueOptions({ path: { workspaceSlug }, query: profile ? { profile } : undefined }),
		refetchInterval: ({ state: { data } }) =>
			overviewActive || (data !== undefined && queueActive(data))
				? QUEUE_POLL_MS
				: BACKGROUND_POLL_MS,
	});
	return panelState(query, (queue) => ({ status: "ready" as const, queue }));
}

/**
 * The period of the same length before `from`, for the overview's totals to be set against. A read
 * of its own, so the overview never waits for it, and nothing but the totals pays for it. It is not
 * re-read, since nothing in it moves. All time has no period before it, so nothing is read and no
 * total is set against anything.
 */
export function usePreviousReviewPeriod(
	workspaceSlug: string,
	from: Date | undefined,
	range: ReviewRange,
	liveOnly?: true,
	bucket?: "DAY",
): PreviousReviewPeriodState {
	const { days } = REVIEW_RANGE_DEFS[range];
	const query = useQuery({
		...getReviewOverviewOptions({
			path: { workspaceSlug },
			// UTC days have one length, so the period before is that many of them.
			query: {
				from: from === undefined ? undefined : new Date(from.getTime() - days * UTC_DAY_MS),
				to: from,
				liveOnly,
				bucket,
			},
		}),
		enabled: from !== undefined,
	});
	if (from === undefined) {
		return { status: "none" };
	}
	return panelState(query, (overview) => ({
		status: "ready" as const,
		period: { overview },
	}));
}

export interface DeliveryBreakdownReads {
	delivered: DeliveredByLocationState;
	withheld: WithheldByReasonState;
}

export function useDeliveryBreakdown(
	workspaceSlug: string,
	scope: OutcomeScope,
	overview: ReviewOverviewState,
): DeliveryBreakdownReads {
	const path = { workspaceSlug };
	// The same UTC days as the tiles count.
	const days = utcDayWindow(scope);
	const live = {
		placeholderData: keepSameSubject({ workspaceSlug }),
		refetchInterval:
			overview.status === "ready" && reviewsActive(overview.overview)
				? ACTIVE_REVIEW_POLL_MS
				: false,
	} as const;
	const deliveredQuery = useQuery({
		...countReviewFeedbackByLocationOptions({
			path,
			query: { ...days, state: [...DELIVERED_STATES] },
		}),
		...live,
	});
	const partlyDeliveredQuery = useQuery({
		...countReviewFeedbackByLocationOptions({
			path,
			query: { ...days, partlyDelivered: true },
		}),
		...live,
	});
	const withheldQuery = useQuery({
		...countReviewFeedbackByReasonOptions({
			path,
			query: { ...days, state: ["WITHHELD"] },
		}),
		...live,
	});
	return {
		delivered: deliveredState(deliveredQuery, partlyDeliveredQuery),
		withheld: panelState(withheldQuery, (counts) => ({
			status: "ready" as const,
			counts,
			stale: withheldQuery.isPlaceholderData,
		})),
	};
}

/** The delivered feedback by location and the partly delivered count, as one state. */
function deliveredState(
	delivered: UseQueryResult<ReasonCount[], unknown>,
	partlyDelivered: UseQueryResult<ReasonCount[], unknown>,
): DeliveredByLocationState {
	if (!delivered.isSuccess || !partlyDelivered.isSuccess) {
		const state = combinePanelStates([queryLoadState(delivered), queryLoadState(partlyDelivered)]);
		return state.status === "error" ? state : { status: "loading" };
	}
	return {
		status: "ready",
		counts: {
			byLocation: delivered.data,
			partlyDelivered: partlyDelivered.data.reduce((sum, entry) => sum + entry.count, 0),
		},
		stale: delivered.isPlaceholderData || partlyDelivered.isPlaceholderData,
	};
}

/**
 * The overview, the review time and the queue each re-read while a review is
 * active, on the overview's word. When the overview says the last one finished, the others may hold
 * a read from just before: read them once more, so the page settles on one answer.
 */
export function useSettleWhenReviewsFinish(workspaceSlug: string, overview: ReviewOverviewState) {
	const queryClient = useQueryClient();
	const active = overview.status === "ready" && reviewsActive(overview.overview);
	const wasActive = useRef(active);
	useEffect(() => {
		const before = wasActive.current;
		wasActive.current = active;
		if (before && !active) {
			void invalidateWorkspaceReads(queryClient, workspaceSlug, SETTLING_READS);
		}
	}, [active, queryClient, workspaceSlug]);
}

const SETTLING_READS: ReadonlySet<string> = new Set([
	"countReviewFeedbackByLocation",
	"countReviewFeedbackByReason",
	"getReviewTiming",
	"getReviewQueue",
	"listReviews",
	"listReviewFeedback",
	"getReviewTabCounts",
]);

/** Keep refreshing while reviews in the range are queued or running. */
function reviewsActive({ reviews }: ReviewOverview): boolean {
	return reviews.queued !== 0 || reviews.running !== 0;
}
