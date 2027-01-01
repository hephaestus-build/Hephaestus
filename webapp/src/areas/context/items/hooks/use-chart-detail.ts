import type { ProviderOrigin } from "@/api/types.gen";
import {
	type ActivityPeriod,
	periodLabel,
	periodUtcDays,
	previousPeriodLabel,
} from "@/areas/context/items/activity/activity-period";
import type { WorkSearch } from "@/areas/context/items/activity/activity-search";
import type { ChartLevel } from "@/areas/context/items/chart-level";
import {
	countedTypes,
	requestTypesOf,
	useMergedRequests,
	usePeriodCounts,
	useYears,
} from "@/areas/context/items/hooks/use-overview-counts";
import { chartDetailOf, type ChartDetailData } from "@/areas/context/items/overview/chart-detail";
import { openWorkOfTypes } from "@/areas/context/items/overview/open-work";
import {
	type OverviewReads,
	overviewFromReads,
} from "@/areas/context/items/overview/overview-reads";
import { useWorkspaceTools } from "@/domain/workspaces/workspace-tools";
import { useNow } from "@/lib/hooks/use-now";
import { combineReadFailures, type PanelState } from "@/lib/panel-state";

export interface ChartDetailRequest {
	workspaceSlug: string;
	/** The address of the page. Its view and its tool scope the reads as they scope the page's. */
	search: WorkSearch;
	level: ChartLevel;
	/** The days of the level: `chartDays`. */
	period: ActivityPeriod;
	/** The connections that the reader sees, in one order. */
	connections: readonly ProviderOrigin[];
}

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
	connections,
}: ChartDetailRequest): PanelState<{ detail: ChartDetailData }> | undefined {
	const own = (search.view ?? "yours") === "yours";
	const { tools } = useWorkspaceTools();
	const types = countedTypes(tools, search.tool);
	const requestTypes = requestTypesOf(types);
	const today = new Date(useNow());
	const days = periodUtcDays(period, today);
	// Only the page of the workspace has the open work and the merged requests.
	const readsPeriod = chart === "measures" || (chart === "openRequests" && !own);
	const readsMerged = (chart === "flows" || chart === "reviewing") && !own;
	const counts = usePeriodCounts(workspaceSlug, readsPeriod ? types : [], days, {
		own,
		connections,
	});
	const merged = useMergedRequests(workspaceSlug, readsMerged ? requestTypes : [], days);
	const years = useYears(workspaceSlug, chart === "years" ? types : [], { own, today });

	if (chart === undefined) {
		return undefined;
	}
	const detailOf = (
		reads: Pick<OverviewReads, "counts" | "openWork" | "flows" | "reviewing" | "years">,
	) => {
		const overview = overviewFromReads({
			period: {
				label: periodLabel(period),
				previous: previousPeriodLabel(period),
			},
			...reads,
			tools,
		});
		return {
			status: "ready" as const,
			detail: chartDetailOf(overview, { chart, query, provider }) ?? {
				period: overview.period,
			},
		};
	};
	// At most one of them has reads: the one that fills the chart.
	const reads = [...counts.reads, ...merged.reads, ...years.reads];
	if (reads.length > 0) {
		const failure = combineReadFailures(reads);
		if (failure !== undefined) {
			return failure;
		}
		return reads.some((read) => read.isPending)
			? { status: "loading" }
			: detailOf({
					counts: counts.counts,
					openWork: own ? [] : openWorkOfTypes(requestTypes, counts.counts),
					flows: merged.flows,
					reviewing: merged.reviewing,
					years: years.years,
				});
	}
	return detailOf({});
}
