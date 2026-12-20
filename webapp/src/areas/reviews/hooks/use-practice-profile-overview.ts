import { useQuery } from "@tanstack/react-query";

import { getOwnPracticeProfileOverviewOptions } from "@/api/@tanstack/react-query.gen";
import { EMPTY_OVERVIEW } from "@/areas/reviews/practice-profile/compose-overview";
import { queryLoadState } from "@/components/common/panel-state";

/**
 * How often the page's review-backed reads refresh while it is open: a review can finish at any
 * moment, and a reader sitting on the page gives the cache no mount or refocus to notice it.
 */
export const PRACTICE_PROFILE_POLL_MS = 60_000;

export function usePracticeProfileOverview(workspaceSlug: string) {
	const query = useQuery({
		...getOwnPracticeProfileOverviewOptions({ path: { workspaceSlug } }),
		refetchInterval: PRACTICE_PROFILE_POLL_MS,
	});
	return { overview: query.data ?? EMPTY_OVERVIEW, state: queryLoadState(query) };
}
