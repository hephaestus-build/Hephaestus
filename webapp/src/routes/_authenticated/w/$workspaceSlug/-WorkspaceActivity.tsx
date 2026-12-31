import { useQuery } from "@tanstack/react-query";
import { getRouteApi } from "@tanstack/react-router";

import {
	getActivityBySourceOptions,
	getSourceActivitySummaryOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	periodFromSearch,
	periodLabel,
	periodQuery,
	periodUtcDays,
	previousPeriodLabel,
} from "@/areas/work/activity/activity-period";
import { workStack } from "@/areas/work/activity/activity-search";
import { sourcesOfTools } from "@/areas/work/activity/activity-source";
import { chartLevelId } from "@/areas/work/chart-level";
import {
	countedTypes,
	requestTypesOf,
	useCodeReviews,
	useMergeTimes,
	useOpenWorkCounts,
	useYears,
} from "@/areas/work/hooks/use-overview-counts";
import type { OverviewBlock } from "@/areas/work/overview/overview-order";
import {
	countsOfSources,
	groupsOfSources,
	overviewFromReads,
	sourcesOf,
} from "@/areas/work/overview/overview-reads";
import { WorkCharts } from "@/areas/work/overview/WorkCharts";
import { narrowsTool, queryOf } from "@/areas/work/work-pages";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import { listLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { useArtworks, workType } from "@/integrations/registry";
import { entryLabel, PAGE_LABELS } from "@/lib/navigation-labels";
import { combineReadFailures } from "@/lib/panel-state";
import { capitalise } from "@/lib/text";
import { useWorkspaceTools } from "@/lib/workspace-tools";

import { ToolWork, toolPageOf } from "./-ToolWork";
import { useWorkFrame, type WorkFrameOf } from "./-use-work-frame";
import { WorkLevels } from "./-WorkLevels";
import { WorkTablePart } from "./-WorkTablePart";

const HEADING_ID = "workspace-activity-heading";

/** What the charts link to: each opens its level over the page. */
const CHART_LINKS = {
	listLink: (query: string) => <WorkLevelLink level={listLevel(query)} />,
	chartLink: (chart: OverviewBlock, provider?: string) => (
		<WorkLevelLink level={listLevel(chartLevelId({ chart, provider, query: {} }))} />
	),
};

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/** The work of the workspace. */
export function WorkspaceActivity() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const frame = useWorkFrame({
		title: PAGE_LABELS["workspace-activity"],
		headingId: HEADING_ID,
	});
	const stackControls = useDetailStack();
	const tool = toolPageOf(search.tool);
	return (
		<>
			{tool === undefined ? (
				<SharedWork workspaceSlug={workspaceSlug} frame={frame} />
			) : (
				<ToolWork tool={tool} workspaceSlug={workspaceSlug} search={search} frame={frame} />
			)}
			<WorkLevels
				workspaceSlug={workspaceSlug}
				stack={workStack(search.detail)}
				onClose={stackControls.close}
				removedFocusId={HEADING_ID}
				pageLabel={entryLabel("workspace-activity")}
				period={periodFromSearch(search)}
			/>
		</>
	);
}

/** The work in the tools that share one list. */
function SharedWork({ workspaceSlug, frame }: { workspaceSlug: string; frame: WorkFrameOf }) {
	const search = Route.useSearch();
	return frame({
		// The charts count all work of everyone, not that of a chosen person, repository or project.
		insights: queryOf(search).person === undefined && !narrowsTool(search) && (
			<WorkspaceCharts workspaceSlug={workspaceSlug} />
		),
		list: <WorkTablePart workspaceSlug={workspaceSlug} />,
	});
}

function WorkspaceCharts({ workspaceSlug }: { workspaceSlug: string }) {
	return <WorkCharts {...useWorkspaceCharts(workspaceSlug)} {...CHART_LINKS} />;
}

function useWorkspaceCharts(workspaceSlug: string) {
	const search = Route.useSearch();
	const { workspaces } = useActiveWorkspaceSlug();
	const sources = sourcesOfTools(
		workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug),
		search.tool,
	);
	const period = periodFromSearch(search);
	const path = { workspaceSlug };
	const readsCode = sources.code.length > 0;
	const code = useQuery({
		...getActivityBySourceOptions({ path, query: periodQuery(period) }),
		enabled: readsCode,
		gcTime: 0,
	});
	const readsOther = sources.other.length > 0;
	const other = useQuery({
		...getSourceActivitySummaryOptions({ path, query: { ...periodQuery(period), own: false } }),
		enabled: readsOther,
		gcTime: 0,
	});
	const { tools } = useWorkspaceTools();
	const types = countedTypes(tools, search.tool);
	const requestTypes = requestTypesOf(types);
	const today = new Date(useNow());
	const days = periodUtcDays(period, today);
	const openWork = useOpenWorkCounts(workspaceSlug, requestTypes);
	const mergeTimes = useMergeTimes(workspaceSlug, requestTypes, days);
	const reviews = useCodeReviews(workspaceSlug, requestTypes, days);
	const years = useYears(workspaceSlug, types, { own: false, today });
	// Each tool names its own counts, so the charts take the words from the tools.
	const artwork = useArtworks(sources.providers);
	return {
		overview: overviewFromReads({
			period: { label: periodLabel(period), previous: previousPeriodLabel(period) },
			// A read that is off keeps its last answer, so a tool that left the workspace would stay on the page.
			summary: readsOther ? countsOfSources(other.data, sources.other) : undefined,
			activityLabel: (tool, kind) => {
				const noun = artwork.get(tool)?.activity?.(kind)?.noun.many;
				return noun === undefined ? undefined : capitalise(noun);
			},
			sources: readsCode ? sourcesOf(groupsOfSources(code.data ?? [], sources.code)) : undefined,
			workType,
			openWork: openWork.openWork,
			flows: mergeTimes.flows,
			reviewing: reviews.reviewing,
			years: years.years,
		}),
		failure: combineReadFailures([
			readsCode ? code : undefined,
			readsOther ? other : undefined,
			...openWork.reads,
			...mergeTimes.reads,
			...reviews.reads,
			...years.reads,
		]),
	};
}
