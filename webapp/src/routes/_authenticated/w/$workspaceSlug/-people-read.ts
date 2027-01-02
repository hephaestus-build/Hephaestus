import type { QueryClient } from "@tanstack/react-query";
import { adapters } from "@/domain/integrations/registry";
import { answeringPages, parseStructureKey } from "@/domain/people/structure";
import { githubPeople } from "@/modules/context/integrations/github/people/github-people-cache";
import { gitlabPeople } from "@/modules/context/integrations/gitlab/people/gitlab-people-cache";
import {
	directoryFilters,
	type Narrowed,
	peopleRead,
} from "@/modules/context/queries/people/people-cache";
import { clearRefusedRead } from "@/runtime/tanstack-query/use-query-read-refusal";

/** What People reads from each tool, by provider. */
export const peopleReads = new Map(
	[githubPeople, gitlabPeople].map((reads) => [reads.provider, reads]),
);

/**
 * The list of the page: the members of the chosen organization, team or group, which its own tool
 * answers, or everybody. Everybody comes in the same shape, with no membership said yet.
 */
export function listRead(
	workspaceSlug: string,
	chosen: string | undefined,
	q?: string,
	narrowed?: Narrowed,
) {
	return (
		(chosen === undefined
			? undefined
			: readsOf(chosen)?.members(workspaceSlug, chosen, directoryFilters(q))) ??
		answeringPages(peopleRead(workspaceSlug, q, narrowed), ({ content }) => ({
			content: content.map((person) => ({ person, memberships: [] })),
		}))
	);
}

/** The reads of the tool that a key of an organization, team or group names. */
export function readsOf(key?: string) {
	return peopleReads.get(parseStructureKey(key)?.tool.toUpperCase() ?? "");
}

/** The tools of which the reader sees something in this workspace, each with what People reads from it. */
export function connectedReads(tools: readonly { key: string; connected?: boolean }[]) {
	return adapters.flatMap((tool) => {
		const reads = peopleReads.get(tool.provider);
		const connected = tools.some(
			(entry) => entry.key === tool.provider && entry.connected === true,
		);
		return reads && connected ? [{ tool, reads }] : [];
	});
}

/**
 * What a hover on a link to the page reads ahead: everybody. The lists of the tools and the members
 * of one team or group wait for the page, which has the tools from the workspace layout.
 */
export async function preloadPeople(
	queryClient: QueryClient,
	workspaceSlug: string,
	narrowed: boolean,
	q?: string,
) {
	if (narrowed) {
		return;
	}
	const people = peopleRead(workspaceSlug, q);
	try {
		await queryClient.infiniteQuery(people);
	} catch (error) {
		clearRefusedRead(queryClient, people.queryKey, error);
	}
}
