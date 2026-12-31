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
			query: {
				place: place === undefined ? undefined : [place],
				automated: false,
				hidden: false,
				q: q?.trim() === "" ? undefined : q?.trim(),
				size: 40,
			},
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
	async function loadPlaces() {
		try {
			return await queryClient.query(places);
		} catch (error) {
			clearRefusedRead(queryClient, places.queryKey, error);
			return [];
		}
	}
	const visible = loadPlaces();
	async function loadPeople() {
		if (place !== undefined) {
			const nodes = await visible;
			if (!nodes.some((node) => node.key === place && node.membersVisible)) {
				return;
			}
		}
		try {
			await queryClient.infiniteQuery(people);
		} catch (error) {
			clearRefusedRead(queryClient, people.queryKey, error);
		}
	}
	await Promise.all([
		queryClient
			.query(tools)
			.catch((error: unknown) => clearRefusedRead(queryClient, tools.queryKey, error)),
		visible,
		loadPeople(),
	]);
}
