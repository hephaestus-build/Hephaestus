import { useQuery } from "@tanstack/react-query";

import { countReviewFeedbackByDestinationOptions } from "@/api/@tanstack/react-query.gen";
import { utcDayWindow } from "@/lib/date-range-search";
import { panelState } from "@/lib/panel-state";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

import type { OutcomeScope } from "@/modules/reviews/history/shared/review-list-target";
import {
	type ReviewOverviewState,
	reviewsActive,
} from "@/modules/reviews/history/shared/review-states";
import type { DeliveredByToolState } from "./DeliveredFeedbackCard";

/** The delivered feedback by tool, over the same UTC days as the tiles count. */
export function useDeliveredByTool(
	workspaceSlug: string,
	scope: OutcomeScope,
	overview: ReviewOverviewState,
): DeliveredByToolState {
	const query = useQuery({
		...countReviewFeedbackByDestinationOptions({
			path: { workspaceSlug },
			query: utcDayWindow(scope),
		}),
		placeholderData: keepSameSubject({ workspaceSlug }),
		refetchInterval:
			overview.status === "ready" && reviewsActive(overview.overview) ? ACTIVE_POLL_MS : false,
	});
	return panelState(query, (counts) => ({
		status: "ready" as const,
		counts,
		stale: query.isPlaceholderData,
	}));
}
