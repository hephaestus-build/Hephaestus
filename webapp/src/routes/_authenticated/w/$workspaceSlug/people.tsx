import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useRouter } from "@tanstack/react-router";
import { ActivityPeriodPicker } from "@/areas/work/activity/ActivityPeriodPicker";
import { ReviewCoverage } from "@/areas/work/activity/ReviewCoverage";
import { useMemberReviews } from "./-use-member-reviews";
import { memberReviewLink } from "./-WorkReviews";

import {
	listMemberWorkOptions,
	getAllTeamsOptions,
	listWorkspacePeopleOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	DEFAULT_ACTIVITY_PRESET,
	periodSearch,
	periodFromSearch,
} from "@/areas/work/activity/activity-period";
import { TeamRoster } from "@/areas/work/activity/TeamRoster";
import { useActivityPeople } from "@/areas/work/hooks/use-activity";
import { PeopleDirectoryPage } from "@/areas/workspaces/people/PeopleDirectoryPage";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { pageHead } from "@/lib/page-title";

import { panelState, queryLoadState } from "@/lib/panel-state";
import { hasScmActivity } from "@/lib/provider/provider-terms";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { useAuth } from "@/runtime/auth/AuthContext";
import { directorySearch } from "./-people-search";
import { PeopleExceptions } from "./-PeopleExceptions";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people")({
	head: pageHead("People"),
	validateSearch: directorySearch,
	staticData: { workspaceAccess: { role: "MEMBER", instanceAdmin: true } },
	component: People,
});

function People() {
	const router = useRouter();
	const { getUserId } = useAuth();
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const navigate = Route.useNavigate();
	const path = { workspaceSlug };
	const peopleOptions = listWorkspacePeopleOptions({
		path,
		query: {
			q: search.q,
			team: search.team === "none" ? undefined : search.team,
			withoutTeam: search.team === "none" || undefined,
			page: search.page ?? 0,
			size: search.size ?? 10,
		},
	});
	const { role, isAdmin, administrationWorkspaceSlug, chromeWorkspace, hasAdminMembership } =
		useWorkspaceAccess();
	const enabled = role !== undefined || administrationWorkspaceSlug !== undefined;
	const teamsOptions = getAllTeamsOptions({ path });
	const people = useQuery({ ...peopleOptions, enabled });
	const teams = useQuery({ ...teamsOptions, enabled });
	useQueryReadRefusal(peopleOptions.queryKey, people.isError, people.error);
	useQueryReadRefusal(teamsOptions.queryKey, teams.isError, teams.error);
	const showAll = search.all ?? !isAdmin;
	const teamView =
		!showAll &&
		search.team === undefined &&
		(search.q ?? "") === "" &&
		role !== undefined &&
		hasScmActivity(chromeWorkspace?.providerType) &&
		(teams.data?.length ?? 0) > 0;
	const staff = hasAdminMembership;
	const standalone = staff && teams.isSuccess && teams.data.length === 0;
	const { activity, work, reviews, period } = useTeamWork(
		workspaceSlug,
		search,
		teamView,
		staff,
		standalone,
	);
	const coverage = staff
		? panelState(reviews, (members) => ({ status: "ready" as const, members }))
		: undefined;
	const setFilter = (patch: Partial<typeof search>) => {
		void navigate({
			search: (previous) => ({ ...previous, ...patch, page: undefined }),
			replace: true,
			resetScroll: false,
		});
	};
	const destination = (page: number) => ({
		to: "/w/$workspaceSlug/people" as const,
		params: path,
		search: { ...search, page: page > 1 ? page - 1 : undefined },
		resetScroll: false,
	});
	return (
		<PeopleDirectoryPage
			workspaceSlug={workspaceSlug}
			readerId={getUserId()}
			exceptions={
				staff ? (
					<>
						<PeopleExceptions
							workspaceSlug={workspaceSlug}
							hasTeams={(teams.data?.length ?? 0) > 0}
						/>
						{standalone && coverage && (
							<div className="flex flex-wrap items-start justify-between gap-3">
								<ReviewCoverage period={period} state={coverage} workspaceSlug={workspaceSlug} />
								<ActivityPeriodPicker
									period={period}
									updating={reviews.isFetching}
									onPeriodChange={(next) => setFilter(periodSearch(next))}
								/>
							</div>
						)}
					</>
				) : undefined
			}
			people={people.isError ? [] : (people.data?.content ?? [])}
			teams={teams.isError ? [] : (teams.data ?? [])}
			state={queryLoadState(people)}
			teamsState={queryLoadState(teams)}
			search={search.q ?? ""}
			team={search.team}
			teamSearch={search.teamSearch ?? ""}
			manage={
				isAdmin ? (
					<Link
						to="/w/$workspaceSlug/people/manage"
						params={path}
						search={{
							q: search.q,
							team: search.team,
							back: Object.keys(search).length > 0 ? search : undefined,
						}}
					/>
				) : undefined
			}
			showAll={showAll}
			teamWork={
				teamView ? (
					<TeamRoster
						reviewLink={memberReviewLink(workspaceSlug)}
						workspaceSlug={workspaceSlug}
						teams={teams.data ?? []}
						search={search.teamSearch ?? ""}
						onSearch={(teamSearch) => setFilter({ teamSearch: teamSearch || undefined })}
						activity={activity}
						coverage={coverage}
						open={panelState(work, (rows) => ({ status: "ready" as const, work: rows }))}
						period={period}
						updating={activity.status === "ready" && activity.stale}
						onPeriodChange={(next) => setFilter(periodSearch(next))}
					/>
				) : undefined
			}
			onShowAll={(all) => setFilter({ all, q: undefined, team: undefined })}
			page={search.page ?? 0}
			pageCount={people.data?.totalPages ?? 0}
			pageLinks={{
				getHref: (page) => router.buildLocation(destination(page)).href,
				renderLink: (props, { page }) =>
					props.href === undefined ? <a {...props} /> : <Link {...props} {...destination(page)} />,
			}}
			onSearch={(q) => setFilter({ q: q || undefined })}
			onTeam={(team) => setFilter({ team })}
			onTeamSearch={(teamSearch) => setFilter({ teamSearch: teamSearch || undefined })}
			onReset={() => setFilter({ q: undefined, team: undefined })}
		/>
	);
}

function useTeamWork(
	workspaceSlug: string,
	search: Pick<ReturnType<typeof directorySearch.parse>, "range" | "from" | "to">,
	teamView: boolean,
	staff: boolean,
	standalone: boolean,
) {
	const path = { workspaceSlug };
	const period = periodFromSearch({ ...search, range: search.range ?? DEFAULT_ACTIVITY_PRESET });
	const activity = useActivityPeople({ workspaceSlug, period, enabled: teamView });
	const reviews = useMemberReviews(workspaceSlug, period, staff && (standalone || teamView));
	const workOptions = listMemberWorkOptions({ path });
	const work = useQuery({ ...workOptions, enabled: teamView });
	useQueryReadRefusal(workOptions.queryKey, work.isError, work.error);

	return { activity, work, reviews, period };
}
