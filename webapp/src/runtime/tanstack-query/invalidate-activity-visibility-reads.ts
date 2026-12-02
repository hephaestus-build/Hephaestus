import type { QueryClient } from "@tanstack/react-query";

import { invalidateWorkspaceReads } from "./invalidate-workspace-reads";

const ACTIVITY_VISIBILITY_READS = new Set([
	"getActivityPeople",
	"getActivityPerson",
	"getActivityPersonWork",
	"getActivityWork",
]);

export async function invalidateActivityVisibilityReads(
	queryClient: QueryClient,
	workspaceSlug: string,
): Promise<void> {
	await invalidateWorkspaceReads(queryClient, workspaceSlug, ACTIVITY_VISIBILITY_READS);
}
