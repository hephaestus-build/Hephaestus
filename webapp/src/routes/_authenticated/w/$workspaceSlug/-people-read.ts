import type { QueryClient } from "@tanstack/react-query";
import { listPeopleInfiniteOptions, listPeopleOptions } from "@/api/@tanstack/react-query.gen";
import { githubPeople } from "@/areas/context/items/github/github-people-cache";
import { gitlabPeople } from "@/areas/context/items/gitlab/gitlab-people-cache";
import type { PeopleException } from "@/areas/context/people/people-address";
import { adapters } from "@/domain/integrations/registry";
import { answeringPages, parseStructureKey } from "@/domain/people/structure";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { clearRefusedRead } from "@/runtime/tanstack-query/use-query-read-refusal";

/** What People reads from each tool, by provider. */
export const peopleReads = new Map(
	[githubPeople, gitlabPeople].map((reads) => [reads.provider, reads]),
);

/** One page of people. The memberships of a page are one read per tool, and it takes 50 people at most. */
export const PEOPLE_PAGE = 40;

const filters = (q?: string) => ({
	automated: false,
	q: q?.trim() === "" ? undefined : q?.trim(),
	size: PEOPLE_PAGE,
});

/** The people for whom one thing is not set up. `tools` are the connected tools of the workspace. */
export interface Narrowed {
	exception: PeopleException;
	tools: readonly string[];
}

/**
 * The list of one exception, or none where it cannot be asked: without a connected tool no account
 * can be missing, and a filter without a tool would list everybody under the name of the exception.
 */
export function narrowedTo(
	exception: PeopleException,
	tools: readonly string[],
): Narrowed | undefined {
	return exception === "accounts-without-member" || tools.length > 0
		? { exception, tools }
		: undefined;
}

/** What the people list takes for an exception. The server gives `unlinked` only to a member admin. */
function exceptionFilter({ exception, tools }: Narrowed) {
	return exception === "accounts-without-member" ? { member: false } : { unlinked: [...tools] };
}

export function peopleRead(workspaceSlug: string, q?: string, narrowed?: Narrowed) {
	const path = { workspaceSlug };
	return {
		...listPeopleInfiniteOptions({
			path,
			// The page has no way to show hidden people, so an admin gets the list that everybody gets.
			query: { ...filters(q), hidden: false, ...(narrowed && exceptionFilter(narrowed)) },
		}),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
}

/** How many names a group of the strip shows before "and more". */
const NAMES = 3;

/** The first people of one exception, for the strip above the list. */
export function exceptionRead(workspaceSlug: string, narrowed: Narrowed) {
	return listPeopleOptions({
		path: { workspaceSlug },
		query: { automated: false, hidden: false, size: NAMES, ...exceptionFilter(narrowed) },
	});
}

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
			: readsOf(chosen)?.members(workspaceSlug, chosen, filters(q))) ??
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
