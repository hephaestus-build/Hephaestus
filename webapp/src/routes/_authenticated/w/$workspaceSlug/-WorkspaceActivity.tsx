import { useQuery } from "@tanstack/react-query";
import { getRouteApi, Link, useLocation } from "@tanstack/react-router";
import { lazy, Suspense } from "react";

import {
	getAllTeamsOptions,
	getWorkspaceTeamOptions,
	listMemberWorkOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ActivityTeam, TeamInfo } from "@/api/types.gen";
import { ACTIVITY_CATEGORY_DEFS } from "@/areas/work/activity/activity-kind-defs";
import { periodFromSearch, periodSearch } from "@/areas/work/activity/activity-period";
import {
	parseActivityStack,
	peopleDir,
	peopleOrder,
	type WorkSearch,
	WORKSPACE_ACTIVITY_LEVEL_KINDS,
} from "@/areas/work/activity/activity-search";
import { teamPaths } from "@/areas/work/activity/team-paths";
import { workLogTitle } from "@/areas/work/activity/work-log-markdown";
import { WorkspaceActivityPage } from "@/areas/work/activity/WorkspaceActivityPage";
import { WorkspaceWeeklyActivity } from "@/areas/work/activity/WorkspaceWeeklyActivity";
import {
	useActivityFacets,
	useActivityPeople,
	useActivityWork,
	useWorkspaceSyncing,
} from "@/areas/work/hooks/use-activity";
import { AwaitingReview } from "@/areas/workspaces/people/MemberWork";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { formatNumber } from "@/lib/numbers";
import { queryLoadState } from "@/lib/panel-state";
import { toScmProviderType } from "@/lib/provider/provider-terms";
import { nonEmpty, useSearchState } from "@/lib/search-params";
import { teamScope } from "@/lib/team-work";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");
const WorkspaceWorkHandoffs = lazy(async () => {
	const { WorkspaceWorkHandoffs: Component } = await import("./-WorkHandoffs");
	return { default: Component };
});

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
			waiting={
				peopleEnabled &&
				(facets.data?.repositories.length ?? 0) > 0 &&
				(search.team === undefined || selectedTeam !== undefined) && (
					<WaitingWork workspaceSlug={workspaceSlug} team={selectedTeam} repo={search.repo} />
				)
			}
			weeklySummary={
				peopleEnabled &&
				(facets.data?.repositories.length ?? 0) > 0 && (
					<WorkspaceWeeklyActivity
						scope={scope}
						providerType={providerType}
						categoryLink={(activityCategory, label) => (
							<InlineLink
								render={
									<Link
										params={{ workspaceSlug }}
										to="/w/$workspaceSlug/work"
										search={{ ...search, list: "timeline", activityCategory, week: undefined }}
									/>
								}
							>
								{label}
							</InlineLink>
						)}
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
				<Suspense fallback={<p role="status">Loading shared work…</p>}>
					<WorkspaceWorkHandoffs
						item={item}
						scope={scope}
						providerType={providerType}
						personLink={personLink}
					/>
				</Suspense>
			)}
		/>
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

function WaitingWork({
	workspaceSlug,
	team,
	repo,
}: {
	workspaceSlug: string;
	team?: TeamInfo;
	repo?: readonly string[];
}) {
	const path = { workspaceSlug };
	const openOptions = listMemberWorkOptions({ path });
	const open = useQuery(openOptions);
	useQueryReadRefusal(openOptions.queryKey, open.isError, open.error);
	const all = useQuery({ ...getAllTeamsOptions({ path }), enabled: team !== undefined });
	const state = queryLoadState(open);
	if (state.status === "error") {
		return <QueryErrorAlert title="Couldn’t load open work" {...state} />;
	}
	if (team && all.isError) {
		return (
			<QueryErrorAlert
				title="Couldn’t load subteams"
				error={all.error}
				onRetry={() => {
					void all.refetch();
				}}
				pending={all.isFetching}
			/>
		);
	}
	if (!open.data || (team && !all.data)) {
		return <Skeleton className="h-16" />;
	}
	const scope = team && teamScope(team, all.data ?? []);
	const repositories = scope
		? scope.repositories.filter((name) => repo === undefined || repo.includes(name))
		: repo;
	return (
		<AwaitingReview
			workspaceSlug={workspaceSlug}
			work={open.data}
			members={scope?.members}
			repositories={repositories}
		/>
	);
}
