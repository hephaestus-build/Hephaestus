import { useQuery } from "@tanstack/react-query";

import { EMPTY_OVERVIEW } from "@/areas/mentoring/conversations/feedback/compose-overview";
import { practiceProfileOverviewRead } from "@/areas/mentoring/conversations/feedback/practice-profile-overview-cache";
import { queryLoadState } from "@/lib/panel-state";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

export function usePracticeProfileOverview(workspaceSlug: string) {
	const query = useQuery({
		...practiceProfileOverviewRead(workspaceSlug),
		refetchInterval: BACKGROUND_POLL_MS,
	});
	return { overview: query.data ?? EMPTY_OVERVIEW, state: queryLoadState(query) };
}
