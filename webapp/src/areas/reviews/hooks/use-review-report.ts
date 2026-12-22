import {
	type InfiniteData,
	type UseInfiniteQueryResult,
	useInfiniteQuery,
	useMutation,
	useQuery,
} from "@tanstack/react-query";
import { combineReadFailures } from "@/components/common/panel-state";

import {
	getReviewOptions,
	getReviewReportOptions,
	listReviewReportItemsInfiniteOptions,
	listReviewReportItemsInfiniteQueryKey,
	listReviewReportProblemsInfiniteOptions,
	listReviewReportProblemsInfiniteQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { exportReviewSarif } from "@/api/sdk.gen";
import type { ScanReportItem, ScanReportProblem } from "@/api/types.gen";
import type { ReportListState } from "@/areas/reviews/admin/practice-reviews/report/report-list-state";
import type {
	ReviewReportState,
	SarifExport,
} from "@/areas/reviews/admin/practice-reviews/report/ReviewReportPage";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import type { ProblemBaselineState } from "@/areas/reviews/vocabulary/scan-baseline-defs";
import type { ScanEntryStatus } from "@/areas/reviews/vocabulary/scan-entry-defs";

import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { useRetryView } from "@/components/common/use-retry-view";
import { attachmentFilename, saveBlobFile } from "@/lib/download";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { useInvalidateOnSettle } from "@/hooks/use-invalidate-on-settle";

const REPORT_PAGE_SIZE = 50;

export interface ReviewReportFilters {
	baseline?: ProblemBaselineState;
	fileStatus?: ScanEntryStatus;
}

export interface ReviewReportData {
	state: ReviewReportState;
	problems: ReportListState<ScanReportProblem>;
	files: ReportListState<ScanReportItem>;
	exportSarif: SarifExport;
}

function listState<TPage extends { content: readonly TEntry[] }, TEntry>(
	query: UseInfiniteQueryResult<InfiniteData<TPage>, unknown>,
	pausedNextPage: boolean,
): ReportListState<TEntry> {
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
 * Active review and report queries poll independently until each reaches a terminal state.
 */
export function useReviewReport(
	workspaceSlug: string,
	reviewId: string,
	filters: ReviewReportFilters,
): ReviewReportData {
	const path = { workspaceSlug, reviewId };
	const reviewOptions = getReviewOptions({ path });
	const reviewQuery = useQuery({
		...reviewOptions,
		refetchInterval: (query) =>
			query.state.data !== undefined && isActiveReview(query.state.data.status)
				? ACTIVE_REVIEW_POLL_MS
				: false,
	});
	useQueryReadRefusal(reviewOptions.queryKey, reviewQuery.isError, reviewQuery.error);
	// A report that the reader may not read answers as unknown, so only a review whose content shows asks for it.
	const shown = reviewQuery.data?.contentState === "SHOWN";
	const reportOptions = getReviewReportOptions({ path });
	const reportQuery = useQuery({
		...reportOptions,
		enabled: shown,
		refetchInterval: (query) =>
			query.state.data !== undefined && isActiveReview(query.state.data.status)
				? ACTIVE_REVIEW_POLL_MS
				: false,
	});
	useQueryReadRefusal(reportOptions.queryKey, reportQuery.isError, reportQuery.error);
	const reportActive = reportQuery.data !== undefined && isActiveReview(reportQuery.data.status);
	const listsPoll = reportActive ? ACTIVE_REVIEW_POLL_MS : false;

	const problemsOptions = listReviewReportProblemsInfiniteOptions({
		path,
		query: { size: REPORT_PAGE_SIZE, baselineState: filters.baseline },
	});
	const problemsQuery = useInfiniteQuery({
		...problemsOptions,
		enabled: shown,
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
		refetchInterval: listsPoll,
	});
	useQueryReadRefusal(problemsOptions.queryKey, problemsQuery.isError, problemsQuery.error);
	const itemsOptions = listReviewReportItemsInfiniteOptions({
		path,
		query: { size: REPORT_PAGE_SIZE, status: filters.fileStatus },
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
	useInvalidateOnSettle(reviewId, reportActive, [
		listReviewReportItemsInfiniteQueryKey({ path }),
		listReviewReportProblemsInfiniteQueryKey({ path }),
	]);

	const download = useMutation({
		mutationFn: async () => {
			const { data, response } = await exportReviewSarif({
				path,
				// Automatic parsing treats SARIF's +json media type as JSON; downloads require a Blob.
				parseAs: "blob",
				throwOnError: true,
			});
			const filename =
				attachmentFilename(response.headers.get("Content-Disposition")) ??
				`hephaestus-review-${reviewId}.sarif`;
			saveBlobFile(data, filename);
		},
	});

	const blocking = [reviewQuery, reportQuery].find(
		(query) => query.isError && (!query.isRefetchError || !queryErrorIsRetryable(query.error)),
	);
	const failure = combineReadFailures([reviewQuery, reportQuery]);
	let state: ReviewReportState;
	if (blocking !== undefined && failure !== undefined) {
		state = { ...failure, error: blocking.error };
	} else if (reviewQuery.data !== undefined && !shown) {
		state = { status: "withheld", review: reviewQuery.data };
	} else if (reviewQuery.data !== undefined && reportQuery.data !== undefined) {
		state = { status: "ready", review: reviewQuery.data, report: reportQuery.data };
	} else {
		state = { status: "loading" };
	}

	const { view, failure: retry } = useRetryView(
		JSON.stringify([workspaceSlug, reviewId]),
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
		exportSarif: {
			pending: download.isPending,
			error: download.error ?? undefined,
			onRun: () => download.mutate(),
		},
	};
}
