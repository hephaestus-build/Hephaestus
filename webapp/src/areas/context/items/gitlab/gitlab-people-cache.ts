import {
	listGitLabGroupMembersInfiniteOptions,
	listGitLabMembershipsOptions,
	listWorkspaceGitLabGroupsOptions,
	listWorkspaceGitLabProjectsOptions,
} from "@/api/@tanstack/react-query.gen";
import { updateGitLabGroup } from "@/api/sdk.gen";
import {
	answering,
	answeringPages,
	factsOf,
	parseStructureKey,
	type PeopleReads,
} from "@/domain/people/structure";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { gitlabMemberships, groupKey, groupPlaces, projectWork } from "./gitlab-places";

export const gitlabPeople: PeopleReads = {
	provider: "GITLAB",
	lists: (workspaceSlug) => {
		const read = { path: { workspaceSlug } };
		return [
			answering(listWorkspaceGitLabGroupsOptions(read), groupPlaces),
			answering(workspaceProjects(workspaceSlug), projectWork),
		];
	},
	members: (workspaceSlug, key, query) => {
		const path = { workspaceSlug, id: parseStructureKey(key)?.id ?? "" };
		return answeringPages(
			{
				...listGitLabGroupMembersInfiniteOptions({ path, query }),
				initialPageParam: { path, query: { cursor: undefined } },
				getNextPageParam: nextCursorOf,
			},
			(page) => page,
		);
	},
	// GitLab says which group gives an inherited or invited membership.
	memberFacts: (key, rows) => factsOf(key, rows, groupKey),
	memberships: (workspaceSlug, person) =>
		answering(
			listGitLabMembershipsOptions({ path: { workspaceSlug }, query: { person } }),
			gitlabMemberships,
		),
	hide: async (write) => updateGitLabGroup({ ...write, throwOnError: true }),
	hides: ["listWorkspaceGitLabGroups"],
};

export const workspaceProjects = (workspaceSlug: string) =>
	listWorkspaceGitLabProjectsOptions({ path: { workspaceSlug } });
