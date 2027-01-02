import type { UseQueryResult } from "@tanstack/react-query";

import { panelState } from "@/lib/panel-state";
import { type WorkspaceTools, workTypeOf } from "@/modules/context/connections/workspace-tools";

/**
 * What a removal erases and keeps, for its dialog. The server names each type of work by its key, and
 * the words are the tools' own. What Hephaestus made from the work goes with it, for every tool. A list that cannot be shown is a failure, never an empty list, so the
 * admin does not remove without having read it.
 */
export function removalState(
	detail: UseQueryResult<{ ending: { removes: string[]; keeps: string[] } }, unknown>,
	{ tools, state }: WorkspaceTools,
) {
	const shown = panelState(detail, ({ ending }) => ({ status: "ready" as const, ...ending }));
	if (shown.status !== "ready" || shown.removes.length === 0) {
		return shown;
	}
	if (state.status !== "ready") {
		return state;
	}
	const words = shown.removes.flatMap((key) => workTypeOf(tools, key)?.type.name.many ?? []);
	if (words.length !== shown.removes.length) {
		return {
			status: "error" as const,
			error: new Error("A type of work has no name."),
			pending: detail.isFetching,
			onRetry: () => {
				void detail.refetch();
			},
		};
	}
	return {
		...shown,
		removes: [
			...words,
			"practice results and feedback about this work",
			"answers in people’s conversations that can repeat this work",
		],
		undo: "If you add it again later, the practice results, feedback and answers do not come back.",
	};
}
