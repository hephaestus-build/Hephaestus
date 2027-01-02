import { type UseQueryResult, useQuery } from "@tanstack/react-query";

import {
	countReviewFeedbackByDestinationOptions,
	countReviewFeedbackByReasonOptions,
} from "@/api/@tanstack/react-query.gen";
import type { FeedbackDestinationCount } from "@/api/types.gen";
import { utcDayWindow } from "@/lib/date-range-search";
import { combinePanelStates, panelState, queryLoadState } from "@/lib/panel-state";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

import type { OutcomeScope } from "@/modules/reviews/history/shared/review-list-target";
import {
	type ReviewOverviewState,
	reviewsActive,
} from "@/modules/reviews/history/shared/review-states";
import { DELIVERED_STATES } from "./delivery-breakdown";
import type { DeliveredByDestinationState, WithheldByReasonState } from "./DeliveryBreakdownCard";

/** Why feedback was not sent, counted over the days of the overview. */
export function withheldByReasonOptions(
	workspaceSlug: string,
	days: ReturnType<typeof utcDayWindow>,
) {
	return countReviewFeedbackByReasonOptions({
		path: { workspaceSlug },
		query: { ...days, state: ["WITHHELD"] },
	});
}

export interface DeliveryBreakdownReads {
	delivered: DeliveredByDestinationState;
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
			overview.status === "ready" && reviewsActive(overview.overview) ? ACTIVE_POLL_MS : false,
	} as const;
	const deliveredQuery = useQuery({
		...countReviewFeedbackByDestinationOptions({
			path,
			query: { ...days, state: [...DELIVERED_STATES] },
		}),
		...live,
	});
	const partlyDeliveredQuery = useQuery({
		...countReviewFeedbackByDestinationOptions({
			path,
			query: { ...days, partlyDelivered: true },
		}),
		...live,
	});
	const withheldQuery = useQuery({
		...withheldByReasonOptions(workspaceSlug, days),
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

/** The delivered feedback by destination and the partly delivered count, as one state. */
function deliveredState(
	delivered: UseQueryResult<FeedbackDestinationCount[], unknown>,
	partlyDelivered: UseQueryResult<FeedbackDestinationCount[], unknown>,
): DeliveredByDestinationState {
	if (!delivered.isSuccess || !partlyDelivered.isSuccess) {
		const state = combinePanelStates([queryLoadState(delivered), queryLoadState(partlyDelivered)]);
		return state.status === "error" ? state : { status: "loading" };
	}
	return {
		status: "ready",
		counts: {
			byDestination: delivered.data,
			partlyDelivered: partlyDelivered.data.reduce((sum, entry) => sum + entry.count, 0),
		},
		stale: delivered.isPlaceholderData || partlyDelivered.isPlaceholderData,
	};
}
