import { useQuery } from "@tanstack/react-query";

import { getSourceActivitySummaryOptions } from "@/api/@tanstack/react-query.gen";
import type { ProviderReference, WorkspaceListItem } from "@/api/types.gen";
import {
	type ActivityPeriod,
	periodLabel,
	periodQuery,
	periodUtcDays,
	previousPeriodLabel,
} from "@/areas/work/activity/activity-period";
import type { WorkSearch } from "@/areas/work/activity/activity-search";
import { pageActivitySelection } from "@/areas/work/activity/activity-source";
import type { ChartLevel } from "@/areas/work/chart-level";
import { useActivityPeople } from "@/areas/work/hooks/use-activity";
import {
	countedRequestTypes,
	useMergeTimes,
	useOpenWorkCounts,
} from "@/areas/work/hooks/use-overview-counts";
import { chartDetailOf, type ChartDetailData } from "@/areas/work/overview/chart-detail";
import {
	countsOfSources,
	type OverviewReads,
	overviewFromReads,
} from "@/areas/work/overview/overview-reads";
import { useNow } from "@/hooks/use-now";
import { useArtworks, workType } from "@/integrations/registry";
import { combineReadFailures, panelState, type PanelState } from "@/lib/panel-state";
import { capitalise } from "@/lib/text";
import { useWorkspaceTools } from "@/lib/workspace-tools";

export interface ChartDetailRequest {
	workspaceSlug: string;
	/** What the reader may read: the connections of the workspace, and those of work they submitted. */
	workspace: Pick<WorkspaceListItem, "activitySources" | "workSources">;
	grants: readonly ProviderReference[];
	/** The address of the page. Its view, its tool and its team scope the reads as they scope the page's. */
	search: WorkSearch;
	level: ChartLevel;
	/** The days of the level: `chartDays`. */
	period: ActivityPeriod;
}

const typeKey = (provider: string, kind: string) => workType(provider, kind)?.key;

/**
 * The detail of the chart of a level, or `undefined` for a level without a chart. It makes the
 * reads that the overview of the page makes, with the days of the level, and only the one that
 * its chart shows. A chart that no read fills tonight has a detail without parts.
 */
export function useChartDetail({
	workspaceSlug,
	search,
	level: { chart, provider, query },
	period,
	workspace,
	grants,
}: ChartDetailRequest): PanelState<{ detail: ChartDetailData }> | undefined {
	const own = (search.view ?? "yours") === "yours";
	const selection = pageActivitySelection(workspace.activitySources, search, [
		...workspace.workSources,
		...grants,
	]);
	const path = { workspaceSlug };
	const scope = { team: own ? undefined : search.team, own, source: selection.sourceKey };
	const readsSummary = chart === "measures" && selection.readOther;
	const summary = useQuery({
		...getSourceActivitySummaryOptions({ path, query: { ...periodQuery(period), ...scope } }),
		enabled: readsSummary,
		gcTime: 0,
	});
	// The calendar of each tool counts the last year, whatever days the level counts.
	const readsYear = chart === "years" && selection.readOther;
	const year = useQuery({
		...getSourceActivitySummaryOptions({ path, query: { range: "1y", ...scope } }),
		enabled: readsYear,
		gcTime: 0,
	});
	const readsPeople = chart === "newcomers" && !own && !selection.hideCodeFilters;
	const people = useActivityPeople({
		workspaceSlug,
		period,
		team: search.team,
		repo: selection.repo,
		enabled: readsPeople,
	});
	// The open work and the time to merge are the workspace's: the reader's own page has neither.
	const readsOpenWork = chart === "openRequests" && !own;
	const readsFlows = chart === "flows" && !own;
	const { tools } = useWorkspaceTools();
	const requestTypes =
		readsOpenWork || readsFlows ? countedRequestTypes({ tools, selection, search }) : [];
	const openWork = useOpenWorkCounts(workspaceSlug, readsOpenWork ? requestTypes : []);
	const mergeTimes = useMergeTimes(
		workspaceSlug,
		readsFlows ? requestTypes : [],
		periodUtcDays(period, new Date(useNow())),
	);
	const artwork = useArtworks(selection.choices.map((source) => source.provider));

	if (chart === undefined) {
		return undefined;
	}
	const detailOf = (
		reads: Pick<OverviewReads, "people" | "summary" | "year" | "openWork" | "flows">,
	) => {
		const overview = overviewFromReads({
			period: {
				label: periodLabel(period),
				previous: previousPeriodLabel(period),
			},
			...reads,
			activityLabel: (tool, kind) => {
				const noun = artwork.get(tool)?.activity?.(kind)?.noun.many;
				return noun === undefined ? undefined : capitalise(noun);
			},
		});
		return {
			status: "ready" as const,
			detail: chartDetailOf(overview, { chart, query, provider }, typeKey) ?? {
				period: overview.period,
			},
		};
	};
	if (readsSummary) {
		return panelState(summary, (data) =>
			detailOf({ summary: countsOfSources(data, selection.otherSources) }),
		);
	}
	if (readsYear) {
		return panelState(year, (data) =>
			detailOf({ year: countsOfSources(data, selection.otherSources) }),
		);
	}
	if (readsPeople) {
		return people.status === "ready" ? detailOf({ people: people.people }) : people;
	}
	if (readsOpenWork || readsFlows) {
		const reads = readsOpenWork ? openWork.reads : mergeTimes.reads;
		const failure = combineReadFailures(reads);
		if (failure !== undefined) {
			return failure;
		}
		return reads.some((read) => read.isPending)
			? { status: "loading" }
			: detailOf(readsOpenWork ? { openWork: openWork.openWork } : { flows: mergeTimes.flows });
	}
	return detailOf({});
}
