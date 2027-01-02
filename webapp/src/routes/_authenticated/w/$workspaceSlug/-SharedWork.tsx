import { getRouteApi } from "@tanstack/react-router";
import { useState } from "react";

import {
	periodFromSearch,
	periodLabel,
	periodUtcDays,
	previousPeriodLabel,
} from "@/areas/context/items/activity/activity-period";
import { chartLevelId } from "@/areas/context/items/chart-level";
import {
	allCharts,
	countedTypes,
	requestTypesOf,
	useMergedRequests,
	usePeriodCounts,
	useYears,
} from "@/areas/context/items/hooks/use-overview-counts";
import { openWorkOfTypes } from "@/areas/context/items/overview/open-work";
import type { OverviewBlock } from "@/areas/context/items/overview/overview-order";
import { overviewFromReads } from "@/areas/context/items/overview/overview-reads";
import { WorkCharts } from "@/areas/context/items/overview/WorkCharts";
import type { WorkFrameOf } from "@/areas/context/items/tool-work";
import { narrowsTool, queryOf } from "@/areas/context/items/work-pages";
import { listLevel } from "@/domain/items/levels/level-kinds";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import { useWorkspaceTools } from "@/domain/workspaces/workspace-tools";
import { useNow } from "@/lib/hooks/use-now";
import { combineReadFailures } from "@/lib/panel-state";

import { useWorkConnections } from "./-use-work-connections";
import { useWorkTablePart } from "./-WorkTablePart";

/** What the charts link to: each opens its level over the page. */
const CHART_LINKS = {
	listLink: (query: string) => <WorkLevelLink level={listLevel(query)} />,
	chartLink: (chart: OverviewBlock, provider?: string) => (
		<WorkLevelLink level={listLevel(chartLevelId({ chart, provider, query: {} }))} />
	),
};

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/** The work in the tools that share one list. */
export function SharedWork({
	workspaceSlug,
	frame,
}: {
	workspaceSlug: string;
	frame: WorkFrameOf;
}) {
	const search = Route.useSearch();
	const { list, listFailed } = useWorkTablePart(workspaceSlug);
	return frame({
		// The charts count all work of everyone, not that of a chosen person or a part of a tool.
		insights: !listFailed && queryOf(search).person === undefined && !narrowsTool(search) && (
			<WorkspaceCharts workspaceSlug={workspaceSlug} />
		),
		list,
	});
}

function WorkspaceCharts({ workspaceSlug }: { workspaceSlug: string }) {
	return <WorkCharts {...useWorkspaceCharts(workspaceSlug)} {...CHART_LINKS} />;
}

function useWorkspaceCharts(workspaceSlug: string) {
	const search = Route.useSearch();
	const period = periodFromSearch(search);
	const { tools } = useWorkspaceTools();
	const types = countedTypes(tools, search.tool);
	const requestTypes = requestTypesOf(types);
	const today = new Date(useNow());
	const days = periodUtcDays(period, today);
	const connections = useWorkConnections(workspaceSlug) ?? [];
	const counts = usePeriodCounts(workspaceSlug, types, days, { own: false, connections });
	const [open, onOpenChange] = useState(false);
	const merged = useMergedRequests(workspaceSlug, open ? requestTypes : [], days);
	const years = useYears(workspaceSlug, open ? types : [], { own: false, today });
	return {
		overview: overviewFromReads({
			period: { label: periodLabel(period), previous: previousPeriodLabel(period) },
			counts: counts.counts,
			tools,
			openWork: openWorkOfTypes(requestTypes, counts.counts),
			flows: merged.flows,
			reviewing: merged.reviewing,
			years: years.years,
		}),
		charts: counts.counts && allCharts({ open, onOpenChange }, [...merged.reads, ...years.reads]),
		failure: combineReadFailures([...counts.reads, ...merged.reads, ...years.reads]),
	};
}
