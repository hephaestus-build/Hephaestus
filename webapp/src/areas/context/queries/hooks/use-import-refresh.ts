import { useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";

import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

/** What the page of Work reads of the work that an import brings, by operation. */
const WORK_READS: ReadonlySet<string> = new Set([
	"listWorkItems",
	"getWorkCounts",
	"getWorkOverview",
	"getWorkDurations",
	"listOutlineDocuments",
	"getOutlineInsights",
	"listOutlineReadableCollections",
]);

/**
 * Reads the work of the page again while a tool of it imports, and once more when the import ends,
 * so new work appears without a reload and the last list is not older than the import.
 */
export function useImportRefresh(workspaceSlug: string, importing: boolean) {
	const queryClient = useQueryClient();
	useEffect(() => {
		if (!importing) {
			return;
		}
		const readAgain = () => {
			void invalidateWorkspaceReads(queryClient, workspaceSlug, WORK_READS);
		};
		const timer = setInterval(readAgain, BACKGROUND_POLL_MS);
		return () => {
			clearInterval(timer);
			readAgain();
		};
	}, [queryClient, workspaceSlug, importing]);
}
