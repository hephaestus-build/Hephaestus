import { useQuery } from "@tanstack/react-query";

import { getActivitySummaryOptions } from "@/api/@tanstack/react-query.gen";
import type { ActivityOverviewState } from "@/areas/work/activity/activity-buckets";
import { periodQuery, previousPeriod } from "@/areas/work/activity/activity-period";
import { workspaceOverview, workspaceTally } from "@/areas/work/activity/activity-tally";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { ActivityScope } from "./use-activity";

export function useWorkspaceSummary(scope: ActivityScope, enabled: boolean): ActivityOverviewState {
	const path = { workspaceSlug: scope.workspaceSlug };
	const filter = { team: scope.team, repo: scope.repo && [...scope.repo] };
	const options = getActivitySummaryOptions({
		path,
		query: { ...periodQuery(scope.period), ...filter },
	});
	const read = useQuery({ ...options, enabled });
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	const before =
		read.data?.comparisonAvailable === true ? previousPeriod(scope.period, read.data) : undefined;
	const earlier = useQuery({
		...getActivitySummaryOptions({ path, query: { ...before?.query, ...filter } }),
		enabled: enabled && before !== undefined,
	});
	return panelState(read, (summary) => ({
		status: "ready",
		stale: false,
		span: { from: summary.from, to: summary.to },
		overview: workspaceOverview(summary),
		previous:
			before && earlier.data?.comparisonAvailable === true && !earlier.isError
				? { name: before.name, tally: workspaceTally(earlier.data.total) }
				: undefined,
	}));
}
