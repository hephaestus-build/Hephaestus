import {
	type InfiniteData,
	type UseInfiniteQueryResult,
	useInfiniteQuery,
	useMutation,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { combineReadFailures } from "@/components/common/panel-state";

import { exportScanSarif } from "@tumaet/hephaestus-sdk/generated/sdk.gen";
import type { ScanReportItem, ScanReportProblem } from "@tumaet/hephaestus-sdk/generated/types.gen";
import {
	getScanOptions,
	getScanQueryKey,
	getScanReportOptions,
	getScanReportQueryKey,
	listScanReportItemsInfiniteOptions,
	listScanReportItemsInfiniteQueryKey,
	listScanReportProblemsInfiniteOptions,
	listScanReportProblemsInfiniteQueryKey,
	listScansQueryKey,
	updateScanStatusMutation,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { isActiveScan, SCAN_POLL_MS } from "@/components/admin/practice-scans/scan-display";
import type { ScanListState } from "@/components/admin/practice-scans/scan-list-state";
import type { ScanAction, ScanReportState } from "@/components/admin/practice-scans/ScanReportPage";
import type { ProblemBaselineState } from "@/components/practice-vocabulary/scan-baseline-defs";
import type { ScanEntryStatus } from "@/components/practice-vocabulary/scan-entry-defs";

import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { useRetryView } from "@/components/common/use-retry-view";
import { attachmentFilename, saveBlobFile } from "@/lib/download";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { useInvalidateOnSettle } from "./use-invalidate-on-settle";

export const SCAN_REPORT_PAGE_SIZE = 50;

export interface ScanReportFilters {
	baseline?: ProblemBaselineState;
	fileStatus?: ScanEntryStatus;
}

export interface ScanReportData {
	state: ScanReportState;
	problems: ScanListState<ScanReportProblem>;
	files: ScanListState<ScanReportItem>;
	cancel: ScanAction;
	exportSarif: ScanAction;
}

function listState<TPage extends { content: readonly TEntry[] }, TEntry>(
	query: UseInfiniteQueryResult<InfiniteData<TPage>, unknown>,
	pausedNextPage: boolean,
): ScanListState<TEntry> {
	const state = infiniteListState(
		query,
		(pages) => ({
			entries: pages.flatMap((page) => page.content),
		}),
		pausedNextPage,
	);
	if (state.status !== "ready") {
		return state;
	}
	return {
		status: "ready",
		entries: state.entries,
		hasNext: state.hasMore,
		loadingMore: state.isLoadingMore,
		loadMoreError: state.loadMoreError,
		refreshFailure: state.refreshFailure,
		onLoadMore: state.onLoadMore,
	};
}

/**
 * Retryable refresh failures retain readable data; refused reads withdraw their cached evidence.
 * Active scan and report queries poll independently until each reaches a terminal state.
 */
export function useScanReport(
	workspaceSlug: string,
	scanId: string,
	filters: ScanReportFilters,
): ScanReportData {
	const queryClient = useQueryClient();
	const path = { workspaceSlug, scanId };
	const scanOptions = getScanOptions({ path });
	const scanQuery = useQuery({
		...scanOptions,
		refetchInterval: (query) =>
			query.state.data !== undefined && isActiveScan(query.state.data.status)
				? SCAN_POLL_MS
				: false,
	});
	useQueryReadRefusal(scanOptions.queryKey, scanQuery.isError, scanQuery.error);
	// A team scan's report reads as an unknown scan's, so only a scan whose content shows asks for it.
	const shown = scanQuery.data?.contentState === "SHOWN";
	const reportOptions = getScanReportOptions({ path });
	const reportQuery = useQuery({
		...reportOptions,
		enabled: shown,
		refetchInterval: (query) =>
			query.state.data !== undefined && isActiveScan(query.state.data.scan.status)
				? SCAN_POLL_MS
				: false,
	});
	useQueryReadRefusal(reportOptions.queryKey, reportQuery.isError, reportQuery.error);
	const reportStatus = reportQuery.data?.scan.status;
	const listsPoll = reportStatus !== undefined && isActiveScan(reportStatus) ? SCAN_POLL_MS : false;

	const problemsOptions = listScanReportProblemsInfiniteOptions({
		path,
		query: { size: SCAN_REPORT_PAGE_SIZE, baselineState: filters.baseline },
	});
	const problemsQuery = useInfiniteQuery({
		...problemsOptions,
		enabled: shown,
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
		refetchInterval: listsPoll,
	});
	useQueryReadRefusal(problemsOptions.queryKey, problemsQuery.isError, problemsQuery.error);
	const itemsOptions = listScanReportItemsInfiniteOptions({
		path,
		query: { size: SCAN_REPORT_PAGE_SIZE, status: filters.fileStatus },
	});
	const itemsQuery = useInfiniteQuery({
		...itemsOptions,
		enabled: shown,
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
		refetchInterval: listsPoll,
	});

	useQueryReadRefusal(itemsOptions.queryKey, itemsQuery.isError, itemsQuery.error);
	// Read lists once after the report becomes terminal; polling alone can stop before their final rows arrive.
	useInvalidateOnSettle(scanId, listsPoll !== false, [
		listScanReportItemsInfiniteQueryKey({ path }),
		listScanReportProblemsInfiniteQueryKey({ path }),
	]);

	const cancel = useMutation({
		...updateScanStatusMutation(),
		onSuccess: (_detail, variables) => {
			const submitted = variables.path;
			void queryClient.invalidateQueries({
				queryKey: getScanQueryKey({ path: submitted }),
				exact: true,
			});
			void queryClient.invalidateQueries({
				queryKey: getScanReportQueryKey({ path: submitted }),
				exact: true,
			});
			void queryClient.invalidateQueries({
				queryKey: listScanReportItemsInfiniteQueryKey({ path: submitted }),
			});
			void queryClient.invalidateQueries({
				queryKey: listScanReportProblemsInfiniteQueryKey({ path: submitted }),
			});
			void queryClient.invalidateQueries({
				queryKey: listScansQueryKey({ path: { workspaceSlug: submitted.workspaceSlug } }),
			});
		},
	});
	const cancelOwnsScan =
		cancel.variables?.path.workspaceSlug === workspaceSlug &&
		cancel.variables.path.scanId === scanId;

	const download = useMutation({
		mutationFn: async () => {
			const { data, response } = await exportScanSarif({
				path,
				// Automatic parsing treats SARIF's +json media type as JSON; downloads require a Blob.
				parseAs: "blob",
				throwOnError: true,
			});
			const filename =
				attachmentFilename(response.headers.get("Content-Disposition")) ??
				`hephaestus-scan-${scanId}.sarif`;
			saveBlobFile(data, filename);
		},
	});

	const blocking = [scanQuery, reportQuery].find(
		(query) => query.isError && (!query.isRefetchError || !queryErrorIsRetryable(query.error)),
	);
	const failure = combineReadFailures([scanQuery, reportQuery]);
	let state: ScanReportState;
	if (blocking !== undefined && failure !== undefined) {
		state = { ...failure, error: blocking.error };
	} else if (scanQuery.data !== undefined && !shown) {
		state = { status: "withheld", scan: scanQuery.data };
	} else if (scanQuery.data !== undefined && reportQuery.data !== undefined) {
		state = {
			status: "ready",
			scan: scanQuery.data,
			report: reportQuery.data,
		};
	} else {
		state = { status: "loading" };
	}

	const { view, failure: retry } = useRetryView(
		JSON.stringify([workspaceSlug, scanId]),
		state,
		failure,
	);
	const problemsPaused = usePausedNextPage(problemsOptions.queryKey, problemsQuery.fetchStatus);
	const itemsPaused = usePausedNextPage(itemsOptions.queryKey, itemsQuery.fetchStatus);
	let shownState = view;
	if (view.status === "ready") {
		shownState = { ...view, refreshFailure: retry };
	} else if (view.status === "error" && retry !== undefined) {
		shownState = { ...view, onRetry: retry.onRetry, pending: retry.pending };
	}
	return {
		state: shownState,
		problems: listState(problemsQuery, problemsPaused),
		files: listState(itemsQuery, itemsPaused),
		cancel: {
			pending: cancelOwnsScan && cancel.isPending,
			error: cancelOwnsScan ? (cancel.error ?? undefined) : undefined,
			onRun: () => cancel.mutate({ path, body: { status: "CANCELLED" } }),
		},
		exportSarif: {
			pending: download.isPending,
			error: download.error ?? undefined,
			onRun: () => download.mutate(),
		},
	};
}
