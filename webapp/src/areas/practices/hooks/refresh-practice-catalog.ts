import type { QueryClient } from "@tanstack/react-query";
import {
	getFeedbackModeRollupQueryKey,
	listPracticeGroupsQueryKey,
	listPracticesQueryKey,
	listAdminPracticePagesQueryKey,
} from "@/api/@tanstack/react-query.gen";

/** A group's tag depends on its members and the settings they inherit. Read the lists together. */
export async function refreshPracticeCatalog(client: QueryClient, workspaceSlug: string) {
	const path = { workspaceSlug };
	await Promise.all([
		client.invalidateQueries({ queryKey: listPracticeGroupsQueryKey({ path }) }),
		client.invalidateQueries({ queryKey: listPracticesQueryKey({ path }) }),
		client.invalidateQueries({ queryKey: listAdminPracticePagesQueryKey({ path }) }),
		client.invalidateQueries({ queryKey: getFeedbackModeRollupQueryKey({ path }) }),
	]);
}
