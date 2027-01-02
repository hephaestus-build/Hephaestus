import { skipToken, useQuery } from "@tanstack/react-query";

import { listPracticeGroupsOptions, listPracticesOptions } from "@/api/@tanstack/react-query.gen";
import { type PanelState, panelState } from "@/lib/panel-state";

/**
 * The groups and the practices that a filter offers. TanStack Query deduplicates by key, so a switch
 * between pages with the same filter asks for none of them again.
 */
export function usePracticeChoices(workspaceSlug: string) {
	const path = { workspaceSlug };
	const groups = useQuery(listPracticeGroupsOptions({ path }));
	const practices = useQuery(listPracticesOptions({ path }));
	return { groups, practices };
}

/** Read the selected practice only when a sheet has its slug. */
export function usePracticeBySlug(workspaceSlug: string, slug: string | undefined) {
	const options = listPracticesOptions({ path: { workspaceSlug } });
	return useQuery({
		...options,
		select: (practices) => practices.find((entry) => entry.slug === slug) ?? null,
		queryFn: slug === undefined ? skipToken : options.queryFn,
	});
}

/** The name of a practice, or its slug if the workspace has none with it. Reads nothing without a slug. */
export function usePracticeName(
	workspaceSlug: string,
	slug: string | undefined,
): PanelState<{ name: string }> {
	const query = usePracticeBySlug(workspaceSlug, slug);
	return panelState(query, (practice) => ({
		status: "ready" as const,
		name: practice?.currentVersion.name ?? slug ?? "",
	}));
}
