import type { QueryClient, QueryKey } from "@tanstack/react-query";
import { listPeopleInfiniteOptions, listToolsOptions } from "@/api/@tanstack/react-query.gen";
import { answeringPages, parseStructureKey } from "@/integrations/places/people";
import { peopleReads } from "@/integrations/places/people-reads";
import { adapters } from "@/integrations/registry";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { clearRefusedRead } from "@/runtime/tanstack-query/use-query-read-refusal";

/** One page of people. The memberships of a page are one read per tool, and it takes 50 people at most. */
export const PEOPLE_PAGE = 40;

const filters = (q?: string) => ({
	automated: false,
	q: q?.trim() === "" ? undefined : q?.trim(),
	size: PEOPLE_PAGE,
});

export function peopleRead(workspaceSlug: string, q?: string) {
	const path = { workspaceSlug };
	return {
		// The page has no way to show hidden people, so an admin gets the list that everybody gets.
		...listPeopleInfiniteOptions({ path, query: { ...filters(q), hidden: false } }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
}

/**
 * The list of the page: the members of the chosen organization, team or group, which its own tool
 * answers, or everybody. Everybody comes in the same shape, with no membership said yet.
 */
export function listRead(workspaceSlug: string, chosen: string | undefined, q?: string) {
	return (
		(chosen === undefined
			? undefined
			: readsOf(chosen)?.members(workspaceSlug, chosen, filters(q))) ??
		answeringPages(peopleRead(workspaceSlug, q), ({ content }) => ({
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

export async function preloadPeople(
	queryClient: QueryClient,
	workspaceSlug: string,
	narrowed: boolean,
	q?: string,
) {
	async function quietly<T>(queryKey: QueryKey, read: () => Promise<T>) {
		try {
			return await read();
		} catch (error) {
			clearRefusedRead(queryClient, queryKey, error);
			return null;
		}
	}
	const tools = listToolsOptions({ path: { workspaceSlug } });
	const people = peopleRead(workspaceSlug, q);
	async function loadStructures() {
		const found = (await quietly(tools.queryKey, async () => queryClient.query(tools))) ?? [];
		await Promise.all(
			connectedReads(found)
				.flatMap(({ reads }) => reads.lists(workspaceSlug))
				.map(async (list) => quietly(list.queryKey, async () => queryClient.query(list))),
		);
	}
	await Promise.all([
		loadStructures(),
		// A narrowed list comes from the members of one team or group, which the page reads itself.
		!narrowed && quietly(people.queryKey, async () => queryClient.infiniteQuery(people)),
	]);
}
