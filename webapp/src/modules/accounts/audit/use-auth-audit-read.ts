import { hashKey, useInfiniteQuery, useMutation, useQuery } from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import type { AdminExportAuthEventsData } from "@/api/types.gen";
import { saveTextFile } from "@/lib/download";
import { formatNumber } from "@/lib/numbers";
import type { AdminAuthAuditPanelProps } from "@/modules/accounts/audit/AdminAuthAuditPanel";
import { auditRows } from "@/modules/accounts/audit/audit-list";
import type { AuditSearch } from "@/modules/accounts/audit/audit-search";
import { authAuditFilters } from "@/modules/accounts/audit/auth-audit-filters";
import {
	authEventCount,
	authEventPages,
	exportAuthEvents,
} from "@/modules/accounts/signin/auth-events-cache";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const PAGE_SIZE = 50;

/**
 * Reads the auth events under `query` as CSV and hands them to the browser as a file named for the
 * day the reader saved it.
 */
async function downloadAuditLog(query: AdminExportAuthEventsData["query"]): Promise<void> {
	const { data, error, response } = await exportAuthEvents(query);
	if (error !== undefined || typeof data !== "string") {
		throw new Error("Export failed");
	}
	const day = new Date().toISOString().slice(0, 10);
	saveTextFile(data, `change-log-${day}.csv`, "text/csv;charset=utf-8;");
	const leftOut = Number(response?.headers.get("X-Left-Out-Count"));
	if (leftOut > 0) {
		toast.warning("The file does not hold every matching event", {
			description: `It leaves out ${formatNumber(leftOut)} matching ${leftOut === 1 ? "event" : "events"}. Narrow the filters to export them.`,
		});
	}
}

/** The instance's sign-in and permission events under the filters of `search`, and their CSV export. */
export function useAuthAuditRead(
	search: AuditSearch,
): Pick<AdminAuthAuditPanelProps, "list" | "total" | "read" | "exporting" | "onExport"> {
	const filters = authAuditFilters(search);
	const listOptions = authEventPages({ size: PAGE_SIZE, ...filters });
	const listQuery = useInfiniteQuery({
		...listOptions,
		initialPageParam: { query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	});
	useQueryReadRefusal(listOptions.queryKey, listQuery.isError, listQuery.error);
	const countOptions = authEventCount(filters);
	const countQuery = useQuery(countOptions);
	useQueryReadRefusal(countOptions.queryKey, countQuery.isError, countQuery.error);
	const exportCsv = useMutation({
		mutationFn: async () => downloadAuditLog(filters),
		onError: () => toast.error("We could not export the change log. Try again."),
	});
	return {
		list: infiniteListState(
			listQuery,
			auditRows,
			usePausedNextPage(listOptions.queryKey, listQuery.fetchStatus),
		),
		total: countQuery.data?.total,
		read: hashKey(listOptions.queryKey),
		exporting: exportCsv.isPending,
		onExport: () => exportCsv.mutate(),
	};
}
