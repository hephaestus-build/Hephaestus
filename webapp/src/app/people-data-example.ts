import { byProvider } from "@/domain/integrations/registry";
import type { MembershipFact } from "@/domain/people/structure";
import {
	githubMemberships,
	githubParts,
	type GitHubMemberships,
	type GitHubStructure,
} from "@/modules/context/integrations/github/people/github-places";
import {
	gitlabMemberships,
	gitlabParts,
	type GitLabMemberships,
	type GitLabStructure,
} from "@/modules/context/integrations/gitlab/people/gitlab-places";
import { directoryData, type ToolStructure } from "@/modules/context/queries/people/directory";

/** The answers of each tool's own lists, as a test or a story gives them. */
export interface ToolLists {
	github?: GitHubStructure;
	gitlab?: GitLabStructure;
}
/** The memberships that each tool gives for the people on the page. */
export interface ToolMemberships {
	github?: readonly GitHubMemberships[];
	gitlab?: readonly GitLabMemberships[];
	/** From the members of the chosen organization, team or group. */
	chosen?: readonly MembershipFact[];
}

/** What the People page makes of the lists, through the functions of each tool. */
export function structuresOf({ github, gitlab }: ToolLists): ToolStructure[] {
	const githubTool = byProvider.get("GITHUB");
	const gitlabTool = byProvider.get("GITLAB");
	return [
		...(github && githubTool ? [{ tool: githubTool, parts: githubParts(github) }] : []),
		...(gitlab && gitlabTool ? [{ tool: gitlabTool, parts: gitlabParts(gitlab) }] : []),
	];
}

/** The memberships in the order of the page: those of the chosen one first. */
export function factsIn({ github = [], gitlab = [], chosen = [] }: ToolMemberships) {
	return [...chosen, ...githubMemberships(github), ...gitlabMemberships(gitlab)];
}

export function directoryOf(
	lists: ToolLists,
	rows: Parameters<typeof directoryData>[1],
	memberships: ToolMemberships = {},
	readerId?: string,
) {
	return directoryData(structuresOf(lists), rows, factsIn(memberships), readerId);
}
