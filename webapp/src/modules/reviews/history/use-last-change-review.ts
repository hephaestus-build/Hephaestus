import { useQuery, useQueryClient } from "@tanstack/react-query";

import { getLastChangeReviewOptions } from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/**
 * What became of the last change that a connection brought. `pollInterval` says how soon to ask
 * again, from whether that change still waits for its review.
 */
export function useLastChangeReview(
	workspaceSlug: string,
	connectionId: number,
	pollInterval: (waiting: boolean) => number | false,
) {
	const client = useQueryClient();
	const options = getLastChangeReviewOptions({
		path: { workspaceSlug },
		query: { connectionId },
	});
	const query = useQuery({
		...options,
		select: ({ change }) => {
			if (!change) {
				return change;
			}
			return {
				title: change.title,
				url: change.url,
				seenAt: change.seenAt,
				status: change.status,
				explanation: change.explanation?.text,
			};
		},
		refetchOnMount: "always",
		refetchInterval: ({ state }) => {
			if (state.status === "error") {
				return false;
			}
			const change = state.data?.change;
			return pollInterval(
				change?.status === "QUEUED" || change?.status === "RUNNING" || change?.reason === "WAITING",
			);
		},
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return {
		latest: panelState(query, (change) =>
			query.isFetchedAfterMount
				? { status: "ready" as const, change }
				: { status: "loading" as const },
		),
		readAgain: () => {
			void client.invalidateQueries({ queryKey: options.queryKey });
		},
	};
}
