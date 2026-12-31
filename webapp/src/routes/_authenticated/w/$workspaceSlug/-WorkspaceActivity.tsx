import { useQuery } from "@tanstack/react-query";
import { getRouteApi } from "@tanstack/react-router";

import {
	getActivityBySourceOptions,
	getSourceActivitySummaryOptions,
} from "@/api/@tanstack/react-query.gen";
import { ActivityProvider } from "@/areas/work/activity/activity-grammar";
import {
	type ActivityPeriod,
	periodFromSearch,
	periodLabel,
	periodQuery,
	periodSearch,
	periodUtcDays,
	previousPeriodLabel,
} from "@/areas/work/activity/activity-period";
import { type WorkSearch, workStack } from "@/areas/work/activity/activity-search";
import { chartLevelId } from "@/areas/work/chart-level";
import {
	type ActivityScope,
	useActivityFacets,
	useActivityPeople,
} from "@/areas/work/hooks/use-activity";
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
import { WorkspaceActivityPage } from "@/areas/work/overview/WorkspaceActivityPage";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import { itemLevel, listLevel, placeLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { useArtworks, workType } from "@/integrations/registry";
import { entryLabel } from "@/lib/navigation-labels";
import { combineReadFailures, panelState } from "@/lib/panel-state";
import { nonEmpty, useSearchState } from "@/lib/search-params";
import { capitalise } from "@/lib/text";
import { useWorkspaceTools } from "@/lib/workspace-tools";

import { useActivityFilters } from "./-use-activity-filters";
import { WorkLevels } from "./-WorkLevels";
import { WorkTablePart } from "./-WorkTablePart";

const HEADING_ID = "workspace-activity-heading";

/** What the Overview links to: each opens its level over the page. */
const OVERVIEW_LINKS = {
	listLink: (query: string) => <WorkLevelLink level={listLevel(query)} />,
	placeLink: (key: string) => <WorkLevelLink level={placeLevel(key)} />,
	itemLink: (id: string, at?: string, type?: string) => (
		<WorkLevelLink level={itemLevel(id, type)} levelSearch={{ at }} />
	),
	chartLink: (chart: OverviewBlock, provider?: string) => (
		<WorkLevelLink level={listLevel(chartLevelId({ chart, provider, query: {} }))} />
	),
};

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

export function WorkspaceActivity() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const { selection, provider, toolFilter } = useActivityFilters(workspace, search);

	const period = periodFromSearch(search);
	const scope = { workspaceSlug, period, team: search.team, repo: selection.repo };
	const { people, facets, ready, groups, overviewReads } = useWorkspaceActivityReads(
		scope,
		selection,
		search,
	);
	// The types of the tools, with the tools' words for their statuses.
	const { tools } = useWorkspaceTools();
	const types = countedTypes({ tools, selection, search });
	const requestTypes = requestTypesOf(types);
	const today = new Date(useNow());
	const openWork = useOpenWorkCounts(workspaceSlug, requestTypes);
	const days = periodUtcDays(period, today);
	const mergeTimes = useMergeTimes(workspaceSlug, requestTypes, days);
	const reviews = useCodeReviews(workspaceSlug, requestTypes, days);
	const years = useYears(workspaceSlug, types, { own: false, today });
	// Each tool names its own counts, so the overview takes the words from the tools.
	const artwork = useArtworks(selection.choices.map((source) => source.provider));
	const workOverview = overviewFromReads({
		period: { label: periodLabel(period), previous: previousPeriodLabel(period) },
		people: ready,
		summary: countsOfSources(overviewReads?.summary.data, selection.otherSources),
		activityLabel: (tool, kind) => {
			const noun = artwork.get(tool)?.activity?.(kind)?.noun.many;
			return noun === undefined ? undefined : capitalise(noun);
		},
		sources: cardSources(groups, ready, provider),
		workType,
		openWork: openWork.openWork,
		flows: mergeTimes.flows,
		reviewing: reviews.reviewing,
		years: years.years,
	});
	const stackControls = useDetailStack();

	const setView = (patch: Partial<WorkSearch>) => {
		void setSearch((previous) => ({ ...previous, ...patch }), { state: true, replace: true });
	};

	return (
		<ActivityProvider value={provider}>
			<WorkspaceActivityPage
				toolFilter={toolFilter}
				groups={groups}
				overview={workOverview}
				overviewError={combineReadFailures([
					overviewReads?.summary,
					...openWork.reads,
					...mergeTimes.reads,
					...reviews.reads,
					...years.reads,
				])}
				{...OVERVIEW_LINKS}
				itemsOnly={!selection.readCode}
				headingId={HEADING_ID}
				table={<WorkTablePart workspaceSlug={workspaceSlug} />}
				period={period}
				onPeriodChange={(next: ActivityPeriod) => setView(periodSearch(next))}
				team={search.team}
				onTeamChange={(team) => setView({ team })}
				repo={search.repo ?? []}
				onRepoChange={(repo) => setView({ repo: nonEmpty(repo) })}
				people={people}
				facets={selection.narrow(facets.data)}
				facetsError={facets.error}
			/>
			<WorkLevels
				workspaceSlug={workspaceSlug}
				stack={workStack(search.detail)}
				onClose={stackControls.close}
				removedFocusId={HEADING_ID}
				pageLabel={entryLabel("workspace-activity")}
				period={period}
			/>
		</ActivityProvider>
	);
}

type WorkspaceReads = ReturnType<typeof useWorkspaceActivityReads>;

/**
 * The people of each code tool, for its card. The read by connection exists only for all tools
 * together. One chosen tool has the people of the page.
 */
function cardSources(
	groups: WorkspaceReads["groups"],
	ready: WorkspaceReads["ready"],
	provider: string | undefined,
) {
	if (groups?.status === "ready") {
		return sourcesOf(groups.groups);
	}
	return provider !== undefined && ready !== undefined ? [{ provider, people: ready }] : undefined;
}

function useWorkspaceActivityReads(
	scope: ActivityScope,
	selection: ReturnType<typeof useActivityFilters>["selection"],
	search: WorkSearch,
) {
	const { workspaceSlug, period } = scope;
	const people = useActivityPeople({
		...scope,
		enabled: !selection.hideCodeFilters,
	});
	const facets = useActivityFacets(
		{ ...scope, enabled: !selection.hideCodeFilters },
		!selection.hasCode,
	);
	const ready = people.status === "ready" ? people.people : undefined;

	const grouped = selection.all && selection.readCode;
	const groupParams = { ...periodQuery(period), team: search.team };
	const groupedRead = useQuery({
		...getActivityBySourceOptions({
			path: { workspaceSlug },
			query: groupParams,
		}),
		enabled: grouped,
		gcTime: 0,
	});
	const summaryRead = useQuery({
		...getSourceActivitySummaryOptions({
			path: { workspaceSlug },
			query: { ...groupParams, own: false, source: selection.sourceKey },
		}),
		enabled: selection.readOther,
		gcTime: 0,
	});
	return {
		people,
		facets,
		ready,
		groups: grouped
			? panelState(groupedRead, (groups) => ({
					status: "ready" as const,
					groups: groupsOfSources(groups, selection.codeSources),
				}))
			: undefined,
		// A read that is off keeps its last answer, so a source that left the workspace would stay on the page.
		overviewReads: selection.readOther ? { summary: summaryRead } : undefined,
	};
}
