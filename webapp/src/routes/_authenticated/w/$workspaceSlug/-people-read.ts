import type { QueryClient } from "@tanstack/react-query";
import {
	listToolsOptions,
	listPlacesOptions,
	listPeopleInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { clearRefusedRead } from "@/runtime/tanstack-query/use-query-read-refusal";

export function peopleRead(workspaceSlug: string, place?: string, q?: string) {
	const path = { workspaceSlug };
	return {
		...listPeopleInfiniteOptions({
			path,
			query: { place, automated: false, q: q?.trim() === "" ? undefined : q?.trim(), size: 40 },
		}),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
}

export async function preloadPeople(
	queryClient: QueryClient,
	workspaceSlug: string,
	place?: string,
	q?: string,
) {
	const tools = listToolsOptions({ path: { workspaceSlug } });
	const places = listPlacesOptions({ path: { workspaceSlug } });
	const people = peopleRead(workspaceSlug, place, q);
	await Promise.all([
		queryClient
			.query(tools)
			.catch((error: unknown) => clearRefusedRead(queryClient, tools.queryKey, error)),
		queryClient
			.query(places)
			.catch((error: unknown) => clearRefusedRead(queryClient, places.queryKey, error)),
		queryClient
			.infiniteQuery(people)
			.catch((error: unknown) => clearRefusedRead(queryClient, people.queryKey, error)),
	]);
}
