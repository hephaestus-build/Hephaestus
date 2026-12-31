import {
	listGitHubMembershipsOptions,
	listGitHubOrganizationMembersInfiniteOptions,
	listGitHubOrganizationsOptions,
	listGitHubRepositoriesOptions,
	listGitHubTeamMembersInfiniteOptions,
	listGitHubTeamsOptions,
} from "@/api/@tanstack/react-query.gen";
import { updateGitHubTeam } from "@/api/sdk.gen";
import {
	answering,
	answeringPages,
	factsOf,
	parseStructureKey,
	type PeopleReads,
} from "@/integrations/people/structure";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { githubMemberships, organizationPlaces, repositoryWork, teamPlaces } from "./people";

export const reads: PeopleReads = {
	provider: "GITHUB",
	lists: (workspaceSlug) => {
		const read = { path: { workspaceSlug } };
		return [
			answering(listGitHubOrganizationsOptions(read), organizationPlaces),
			answering(listGitHubTeamsOptions(read), teamPlaces),
			answering(listGitHubRepositoriesOptions(read), repositoryWork),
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
