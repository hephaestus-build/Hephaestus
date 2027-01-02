import {
	listGitHubMembershipsOptions,
	listGitHubOrganizationMembersInfiniteOptions,
	listGitHubOrganizationsOptions,
	listGitHubRepositoriesOptions,
	listGitHubTeamMembersInfiniteOptions,
	listGitHubTeamMembersQueryKey,
	listGitHubTeamsOptions,
} from "@/api/@tanstack/react-query.gen";
import { updateGitHubTeam } from "@/api/sdk.gen";
import {
	answering,
	answeringPages,
	factsOf,
	parseStructureKey,
	type PeopleReads,
} from "@/domain/people/structure";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { githubMemberships, organizationPlaces, repositoryWork, teamPlaces } from "./github-places";

export const githubTeams = (workspaceSlug: string) =>
	listGitHubTeamsOptions({ path: { workspaceSlug } });

export const githubTeamMembersKey = (workspaceSlug: string, id: string) =>
	listGitHubTeamMembersQueryKey({ path: { workspaceSlug, id } });

export const githubPeople: PeopleReads = {
	provider: "GITHUB",
	lists: (workspaceSlug) => {
		const read = { path: { workspaceSlug } };
		return [
			answering(listGitHubOrganizationsOptions(read), organizationPlaces),
			answering(githubTeams(workspaceSlug), teamPlaces),
			answering(workspaceRepositories(workspaceSlug), repositoryWork),
		];
	},
	members: (workspaceSlug, key, query) => {
		const { noun, id = "" } = parseStructureKey(key) ?? {};
		const path = { workspaceSlug, id };
		const pages = {
			initialPageParam: { path, query: { cursor: undefined } },
			getNextPageParam: nextCursorOf,
		};
		return noun === "team"
			? answeringPages(
					{ ...listGitHubTeamMembersInfiniteOptions({ path, query }), ...pages },
					(page) => page,
				)
			: answeringPages(
					{ ...listGitHubOrganizationMembersInfiniteOptions({ path, query }), ...pages },
					(page) => page,
				);
	},
	memberFacts: (key, rows) => factsOf(key, rows),
	memberships: (workspaceSlug, person) =>
		answering(
			listGitHubMembershipsOptions({ path: { workspaceSlug }, query: { person } }),
			githubMemberships,
		),
	// Only a team can be hidden.
	hide: async (write) => updateGitHubTeam({ ...write, throwOnError: true }),
	hides: ["listGitHubTeams"],
};

export const workspaceRepositories = (workspaceSlug: string) =>
	listGitHubRepositoriesOptions({ path: { workspaceSlug } });
