import { listPeopleInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";

export function peopleRead(workspaceSlug: string, place?: string, q?: string) {
	const path = { workspaceSlug };
	return {
		...listPeopleInfiniteOptions({
			path,
			query: { place, q: q?.trim() === "" ? undefined : q?.trim(), size: 40 },
		}),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
}
