import { useQuery } from "@tanstack/react-query";

import { getOwnPracticeProfileOverviewOptions } from "@/api/@tanstack/react-query.gen";
import { EMPTY_OVERVIEW } from "@/areas/reviews/practice-profile/compose-overview";
import { queryLoadState } from "@/components/common/panel-state";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

export function usePracticeProfileOverview(workspaceSlug: string) {
	const query = useQuery({
		...getOwnPracticeProfileOverviewOptions({ path: { workspaceSlug } }),
		refetchInterval: BACKGROUND_POLL_MS,
	});
	return { overview: query.data ?? EMPTY_OVERVIEW, state: queryLoadState(query) };
}
