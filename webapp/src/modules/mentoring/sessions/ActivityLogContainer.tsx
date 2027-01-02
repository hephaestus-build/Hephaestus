import { useInfiniteQuery } from "@tanstack/react-query";

import { getHephaestusActivityInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";

import { ActivityLog } from "./ActivityLog";
import { PERSONAL_READ } from "./personal-read";

export function ActivityLogContainer({ workspaceSlug }: { workspaceSlug: string }) {
	const path = { workspaceSlug };
	const options = {
		...getHephaestusActivityInfiniteOptions({ path }),
		...PERSONAL_READ,
		initialPageParam: { path },
		getNextPageParam: (page: { nextCursor?: string }) =>
			page.nextCursor === undefined ? undefined : { path, query: { cursor: page.nextCursor } },
	};
	const activity = useInfiniteQuery({ ...options, refetchInterval: 15_000 });
	const paused = usePausedNextPage(options.queryKey, activity.fetchStatus);
	return (
		<ActivityLog
			workspaceSlug={workspaceSlug}
			state={infiniteListState(
				activity,
				(pages) => ({
					// The server reads forward from the oldest entry, and the page shows the newest first.
					entries: pages
						.flatMap((page) => page.content)
						.reverse()
						.map(({ at, ...entry }) => ({ ...entry, at: new Date(at) })),
				}),
				paused,
			)}
		/>
	);
}
