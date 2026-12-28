import { useQuery } from "@tanstack/react-query";
import { getRouteApi, Link, useLocation } from "@tanstack/react-router";
import type { ReactElement } from "react";

import { getWorkspaceTeamOptions } from "@/api/@tanstack/react-query.gen";
import type { ActivityTeam } from "@/api/types.gen";
import { selectedActivityWeek } from "@/areas/work/activity/activity-buckets";
import { ACTIVITY_CATEGORY_DEFS } from "@/areas/work/activity/activity-kind-defs";
import { periodFromSearch, periodSearch } from "@/areas/work/activity/activity-period";
import {
	parseActivityStack,
	peopleDir,
	peopleOrder,
	type WorkSearch,
	WORKSPACE_ACTIVITY_LEVEL_KINDS,
} from "@/areas/work/activity/activity-search";
import {
	ActivityWeeklySummary,
	type ActivityWeekPicker,
} from "@/areas/work/activity/ActivityWeeklySummary";
import { ActivityWorkLog } from "@/areas/work/activity/ActivityWorkLog";
import { teamPaths } from "@/areas/work/activity/team-paths";
import { workLogTitle } from "@/areas/work/activity/work-log-markdown";
import { WorkEventSequence } from "@/areas/work/activity/WorkEventSequence";
import { WorkspaceActivityPage } from "@/areas/work/activity/WorkspaceActivityPage";
import {
	useActivityFacets,
	useActivityPeople,
	useActivityWork,
	useWorkspaceSyncing,
	type ActivityScope,
} from "@/areas/work/hooks/use-activity";
import { useWorkspaceSummary } from "@/areas/work/hooks/use-workspace-summary";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { formatNumber } from "@/lib/numbers";
import {
	projectActivityLabel,
	type ProviderType,
	toScmProviderType,
} from "@/lib/provider/provider-terms";
import { nonEmpty, useSearchState } from "@/lib/search-params";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

export function WorkspaceActivity() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const returnTo = useLocation({ select: ({ href }) => href });
	const oldLevel = parseActivityStack(search.detail, WORKSPACE_ACTIVITY_LEVEL_KINDS).at(-1)?.target;
	const setSearch = useSearchState();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const providerType = toScmProviderType(workspace?.providerType);
	const period = periodFromSearch(search);
	const scope = { workspaceSlug, period, team: search.team, repo: search.repo };
	const peopleEnabled = search.list === "people";
	const people = useActivityPeople({ ...scope, enabled: peopleEnabled });
	const facets = useActivityFacets({ ...scope, enabled: peopleEnabled });
	const ready = people.status === "ready" ? people.people : undefined;
	const syncing = useWorkspaceSyncing(workspaceSlug, ready?.people.length === 0);
	const selected = facets.data?.teams.find(
		(team) => team.key === search.team || String(team.id) === search.team,
	);
	const teamQuery = useQuery({
		...getWorkspaceTeamOptions({ path: { workspaceSlug, teamId: selected?.id ?? 0 } }),
		enabled: selected !== undefined,
	});
	const selectedTeam = teamQuery.isError ? undefined : teamQuery.data;
	const activityRepositoryIds = new Set(facets.data?.repositories.map(({ id }) => id));
	const readable =
		selectedTeam?.repositories.filter(({ id }) => activityRepositoryIds.has(id)) ?? [];
	const included = readable.filter((repository) => !repository.hiddenFromContributions);
	const labels =
		selectedTeam?.labels
			.filter((label) => included.some((repo) => repo.id === label.repository?.id))
			.map((label) => label.name) ?? [];
	const timeline = useActivityWork({
		...scope,
		workspace: true,
		kinds:
			!peopleEnabled && search.activityCategory
				? ACTIVITY_CATEGORY_DEFS[search.activityCategory].kinds
				: undefined,
		copy: {
			title: workspaceWorkTitle(selected, facets.data?.teams, search.team, workspace?.displayName),
			providerType,
			people: true,
		},
	});
	const setView = (view: Partial<WorkSearch>) => {
		void setSearch((previous) => ({ ...previous, ...view }), { state: true, replace: true });
	};
	const personLink = (person: { id: number | string }) => (
		<Link
			to="/w/$workspaceSlug/people/$personId"
			params={{ workspaceSlug, personId: `scm-${person.id}` }}
			search={{
				...periodSearch(period),
				category:
					search.activityCategory ?? (oldLevel?.kind === "activity" ? oldLevel.category : "all"),
				team: search.team,
				repo: search.repo,
				returnTo,
			}}
		/>
	);

	return (
		<WorkspaceActivityPage
			headingId="workspace-activity-heading"
			syncing={syncing}
			view={search.list}
			onViewChange={(list) => setView({ list, activityCategory: undefined })}
			providerType={providerType}
			period={period}
			onPeriodChange={(next) => setView({ ...periodSearch(next), week: undefined })}
			team={selected === undefined ? search.team : String(selected.id)}
			onTeamChange={(team) => setView({ team })}
			teamSummary={
				selectedTeam && (
					<p className="text-sm text-muted-foreground">
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/teams/$teamId"
									params={{ workspaceSlug, teamId: String(selectedTeam.id) }}
								/>
							}
						>
							{selectedTeam.name}
						</InlineLink>
						{" · "}
						{selectedTeam.hidden
							? "Hidden from workspace activity"
							: `Counts ${formatNumber(included.length)} of ${formatNumber(readable.length)} repositories`}
						{labels.length > 0 && ` · Review labels: ${[...new Set(labels)].join(", ")}`}
					</p>
				)
			}
			repo={search.repo ?? []}
			onRepoChange={(repo) => setView({ repo: nonEmpty(repo) })}
			order={peopleOrder(search.sort, search.dir)}
			onOrderChange={({ sort, desc }) => setView({ sort, dir: peopleDir(sort, desc) })}
			people={people}
			personLink={personLink}
			automationLink={(person) => (
				<PeopleLink
					subject={{ kind: "person", name: person.name, avatarUrl: person.avatarUrl }}
					render={personLink(person)}
				/>
			)}
			facets={facets.data}
			facetsError={facets.error}
			timeline={timeline}
			weeklySummary={
				peopleEnabled &&
				(facets.data?.repositories.length ?? 0) > 0 && (
					<WorkspaceWeeklyWork
						scope={scope}
						providerType={providerType}
						search={search}
						week={{ day: search.week, onChange: (day) => setView({ week: day }) }}
						personLink={personLink}
					/>
				)
			}
			scopedTimelineNotice={
				search.activityCategory && (
					<div className="mb-4 flex flex-wrap items-center gap-3 text-sm">
						<span>{ACTIVITY_CATEGORY_DEFS[search.activityCategory].label(providerType)}</span>
						<Button
							size="sm"
							variant="outline"
							onClick={() => setView({ activityCategory: undefined })}
						>
							All work
						</Button>
					</div>
				)
			}
			workEvents={(item) => (
				<WorkEventSequence
					item={item}
					scope={scope}
					providerType={providerType}
					personLink={personLink}
				/>
			)}
		/>
	);
}

function WorkspaceWeeklyWork({
	scope,
	providerType,
	search,
	week,
	personLink,
}: {
	scope: ActivityScope;
	providerType: ProviderType;
	search: WorkSearch;
	week: ActivityWeekPicker;
	personLink: (person: { id: number | string }) => ReactElement;
}) {
	const summary = useWorkspaceSummary(scope, true);
	const selection = selectedActivityWeek(summary, week.day);
	const log = useActivityWork(
		{
			...scope,
			workspace: true,
			copy: { title: "Work", providerType, people: true },
			enabled: selection !== undefined,
		},
		selection?.span,
	);
	if (
		summary.status === "ready" &&
		Object.values(summary.overview.tally).every((count) => count === 0)
	) {
		return null;
	}
	return (
		<>
			<Section size="lg" title={`${projectActivityLabel(providerType)} by week`}>
				<ActivityWeeklySummary
					state={summary}
					week={week}
					providerType={providerType}
					categoryLink={(activityCategory, label) => (
						<InlineLink
							className="w-fit"
							render={
								<Link
									params={{ workspaceSlug: scope.workspaceSlug }}
									to="/w/$workspaceSlug/work"
									search={{ ...search, list: "timeline", activityCategory, week: undefined }}
								/>
							}
						>
							<span className="inline-flex items-center gap-2 font-medium">{label}</span>
						</InlineLink>
					)}
				/>
			</Section>
			{selection && (
				<Section
					size="lg"
					title={`Work for ${utcBucketLabel(selection.start, "WEEK", selection.span)}`}
					actions={
						<Button size="sm" variant="outline" onClick={() => week.onChange(undefined)}>
							Clear week
						</Button>
					}
				>
					<ActivityWorkLog
						state={log}
						providerType={providerType}
						personLink={personLink}
						subject={{ people: "several" }}
					/>
				</Section>
			)}
		</>
	);
}

function workspaceWorkTitle(
	team: ActivityTeam | undefined,
	teams: readonly ActivityTeam[] | undefined,
	teamKey: string | undefined,
	workspaceName: string | undefined,
) {
	const teamName =
		teamPaths(teams ?? []).find(({ key }) => key === String(team?.id))?.label ?? teamKey;
	return workLogTitle(teamName ?? workspaceName ?? "Activity");
}
