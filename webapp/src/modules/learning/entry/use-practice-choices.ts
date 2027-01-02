import { skipToken, useQuery } from "@tanstack/react-query";

import { listManagedEntriesOptions } from "@/api/@tanstack/react-query.gen";
import type { ManagedLearningEntry } from "@/api/types.gen";
import { type PanelState, panelState } from "@/lib/panel-state";

/** A draft of a practice that was never published has no review, so no filter offers it. */
function publishedPractices(entries: readonly ManagedLearningEntry[]) {
	return entries.filter(({ type, state }) => type === "PRACTICE" && state !== "DRAFT");
}

/**
 * The practices that a filter offers, also those that the workspace archived. TanStack Query
 * deduplicates by key, so a switch between pages with the same filter asks for none of them again.
 */
export function usePracticeChoices(
	workspaceSlug: string,
	{ enabled = true }: { enabled?: boolean } = {},
) {
	return useQuery({
		...listManagedEntriesOptions({ path: { workspaceSlug } }),
		enabled,
		select: publishedPractices,
	});
}

/** The name of a practice, or its key if the workspace has none with it. Reads nothing without a key. */
export function usePracticeName(
	workspaceSlug: string,
	key: string | undefined,
): PanelState<{ name: string }> {
	const options = listManagedEntriesOptions({ path: { workspaceSlug } });
	const query = useQuery({
		...options,
		queryFn: key === undefined ? skipToken : options.queryFn,
	});
	return panelState(query, (entries) => ({
		status: "ready" as const,
		name: entries.find((entry) => entry.key === key)?.name ?? key ?? "",
	}));
}
