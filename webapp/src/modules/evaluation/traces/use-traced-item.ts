import { skipToken, useQuery } from "@tanstack/react-query";

import { getItemEvaluationTraceOptions } from "@/api/@tanstack/react-query.gen";
import type { ItemRef, ItemTrace } from "@/api/types.gen";
import { type PanelState, panelState } from "@/lib/panel-state";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

/** The work that a trace is about. Reads nothing without an id. */
export function useTracedItem(
	workspaceSlug: string,
	itemId: string | undefined,
): PanelState<{ item: ItemRef }> {
	const options = getItemEvaluationTraceOptions({ path: { workspaceSlug, itemId: itemId ?? "" } });
	const query = useQuery({
		...options,
		queryFn: itemId === undefined ? skipToken : options.queryFn,
	});
	return panelState(query, ({ item }) => ({ status: "ready" as const, item }));
}

/** What happened to one item, read again while `isRunning` says that a review of it runs. */
export function useItemTrace(
	workspaceSlug: string,
	itemId: string,
	isRunning: (trace: ItemTrace | undefined) => boolean,
) {
	return useQuery({
		...getItemEvaluationTraceOptions({ path: { workspaceSlug, itemId } }),
		retry: false,
		refetchInterval: ({ state }) => (isRunning(state.data) ? ACTIVE_POLL_MS : false),
	});
}
