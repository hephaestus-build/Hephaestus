import { useQuery } from "@tanstack/react-query";
import { getRouteApi, Link, useLocation } from "@tanstack/react-router";

import { getWorkspaceTeamOptions } from "@/api/@tanstack/react-query.gen";
import type { ActivityTeam } from "@/api/types.gen";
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
import {
	useActivityFacets,
	useActivityPeople,
	useActivityWork,
	useWorkspaceSyncing,
} from "@/areas/work/hooks/use-activity";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { InlineLink } from "@/components/ui/inline-link";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { formatNumber } from "@/lib/numbers";
import { toScmProviderType } from "@/lib/provider/provider-terms";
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
		copy: {
			title: workspaceWorkTitle(selected, facets.data?.teams, search.team, workspace?.displayName),
			providerType,
			people: true,
		},
	});
	const setView = (view: Partial<WorkSearch>) => {
		void setSearch((previous) => ({ ...previous, ...view }), { state: true, replace: true });
	};

	return (
		<WorkspaceActivityPage
			headingId="workspace-activity-heading"
			syncing={syncing}
			view={search.list}
			onViewChange={(list) => setView({ list })}
			providerType={providerType}
			period={period}
			onPeriodChange={(next) => setView(periodSearch(next))}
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
			personLink={(person) => (
				<Link
					to="/w/$workspaceSlug/people/$personId"
					params={{ workspaceSlug, personId: `scm-${person.id}` }}
					search={{
						...periodSearch(period),
						category: oldLevel?.kind === "activity" ? oldLevel.category : "all",
						team: search.team,
						repo: search.repo,
						returnTo,
					}}
				/>
			)}
			automationLink={(person) => (
				<PeopleLink
					subject={{ kind: "person", name: person.name, avatarUrl: person.avatarUrl }}
					render={
						<Link
							to="/w/$workspaceSlug/people/$personId"
							params={{ workspaceSlug, personId: `scm-${person.id}` }}
							search={{
								...periodSearch(period),
								category: oldLevel?.kind === "activity" ? oldLevel.category : "all",
								team: search.team,
								repo: search.repo,
								returnTo,
							}}
						/>
					}
				/>
			)}
			facets={facets.data}
			facetsError={facets.error}
			timeline={timeline}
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
