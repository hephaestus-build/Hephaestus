import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useRouter } from "@tanstack/react-router";
import { z } from "zod";

import { getAllTeamsOptions, listWorkspacePeopleOptions } from "@/api/@tanstack/react-query.gen";
import { PeopleDirectoryPage } from "@/areas/workspaces/people/PeopleDirectoryPage";
import { OwnTeamProjects } from "@/areas/workspaces/team-projects/OwnTeamProjects";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { pageHead } from "@/lib/page-title";
import { queryLoadState } from "@/lib/panel-state";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { membersRead, viewOf } from "./-members-read";
import { PeopleAdmin } from "./-PeopleAdmin";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people")({
	head: pageHead("People"),
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	validateSearch: z.object({
		q: z
			.union([z.string().max(200), z.number().transform(String)])
			.optional()
			.catch(undefined),
		team: z.coerce
			.string()
			.regex(/^(?:[1-9][0-9]*|none)$/u)
			.optional()
			.catch(undefined),
		teamSearch: z.string().max(200).optional().catch(undefined),
		grouped: z.boolean().optional().catch(undefined),
		all: z.boolean().optional().catch(undefined),
		tree: z.boolean().optional().catch(undefined),
		former: z.boolean().optional().catch(undefined),
		hidden: z.boolean().optional().catch(undefined),
		sort: z.enum(["name", "username"]).optional().catch(undefined),
		desc: z.boolean().optional().catch(undefined),
		page: z.coerce.number().int().min(0).optional().catch(undefined),
		size: z.coerce.number().int().min(10).max(50).optional().catch(undefined),
	}),
	beforeLoad: ({ search }) => ({ peopleSearch: search }),
	loader: async ({ context, params: { workspaceSlug } }) => {
		const { queryClient, peopleSearch } = context;
		const membership =
			context.workspace && (await resolveWorkspaceMembership(queryClient, workspaceSlug));
		if (
			peopleSearch.tree !== true &&
			(context.administrationWorkspace !== undefined ||
				hasMinimumWorkspaceRole(membership?.role, "ADMIN"))
		) {
			prefetchPageRead(queryClient, membersRead(workspaceSlug, viewOf(peopleSearch), peopleSearch));
		}
	},
	staticData: { workspaceAccess: { role: "MEMBER", instanceAdmin: true } },
	component: People,
});

function People() {
	const access = useWorkspaceAccess();
	if (access.isAdmin || access.administrationWorkspaceSlug !== undefined) {
		return <PeopleAdmin />;
	}
	return <MemberDirectory />;
}

function MemberDirectory() {
	const router = useRouter();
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
	const { role } = useWorkspaceAccess();
	const teamsOptions = getAllTeamsOptions({ path });
	const people = useQuery({ ...peopleOptions, enabled: role !== undefined });
	const teams = useQuery({ ...teamsOptions, enabled: role !== undefined });
	useQueryReadRefusal(peopleOptions.queryKey, people.isError, people.error);
	useQueryReadRefusal(teamsOptions.queryKey, teams.isError, teams.error);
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
			people={people.isError ? [] : (people.data?.content ?? [])}
			teams={teams.isError ? [] : (teams.data ?? [])}
			state={queryLoadState(people)}
			teamsState={queryLoadState(teams)}
			search={search.q ?? ""}
			team={search.team}
			teamSearch={search.teamSearch ?? ""}
			teamProjects={
				role === undefined ? undefined : <OwnTeamProjects workspaceSlug={workspaceSlug} />
			}
			showAll={search.all === true}
			onShowAll={(all) => setFilter({ all: all || undefined, q: undefined, team: undefined })}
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
