import { skipToken, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import {
	cancelReviewMutation,
	getReviewFileCoverageOptions,
	getReviewOptions,
	getReviewTabCountsQueryKey,
	getReviewTraceOptions,
	listReviewFeedbackChecksOptions,
	listReviewFeedbackOptions,
	listReviewsQueryKey,
	listReviewCallsOptions,
} from "@/api/@tanstack/react-query.gen";
import type {
	FeedbackCheck,
	ReviewDetail,
	ReviewFileCoverage,
	ReviewCalls,
	ReviewTrace,
} from "@/api/types.gen";
import {
	ACTIVE_REVIEW_POLL_MS,
	PRACTICE_REVIEW_READS,
} from "@/areas/reviews/admin/practice-reviews/review-search";
import type { ReviewActionsProps } from "@/areas/reviews/admin/practice-reviews/ReviewActions";
import { nothingPostedSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import {
	feedbackPending,
	isActiveReview,
} from "@/components/practice-vocabulary/review-status-defs";
import {
	combineReadFailures,
	keepsLastRead,
	lastReadState,
	type PanelState,
} from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { BACKGROUND_POLL_MS, retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { useInvalidateOnSettle } from "@/hooks/use-invalidate-on-settle";

import { CALL_REFRESH_MS } from "./use-review-call-detail";

function hasFailures(review: ReviewDetail | undefined) {
	return review?.practices.some((practice) => practice.failures !== undefined) === true;
}

export interface ReviewController {
	review: PanelState<{ review: ReviewDetail }>;
	/** Set while the connection or the server fails, so the parts that are ready show their last known state. */
	refreshFailure: RefreshFailure | undefined;
	feedbackChecks: PanelState<{ checks: FeedbackCheck[] }>;
	coverage: PanelState<{ coverage: ReviewFileCoverage }> | undefined;
	calls: PanelState<{ journal: ReviewCalls }>;
	/** Absent where the review shows no observations, so there is nothing to add to its list. */
	trace: PanelState<{ trace: ReviewTrace }> | undefined;
	nothingPosted: string | undefined;
	cancellation: ReviewActionsProps;
}

function isMoving(review: ReviewDetail): boolean {
	return (
		isActiveReview(review.status) ||
		(review.runtime?.jobs ?? []).some((job) => job.processingStatus === "PENDING")
	);
}

function callInterval(review: ReviewDetail | undefined) {
	if (review !== undefined && isMoving(review)) {
		return ACTIVE_REVIEW_POLL_MS;
	}
	return hasFailures(review) ? CALL_REFRESH_MS : false;
}

export function useReviewController(workspaceSlug: string, reviewId: string): ReviewController {
	const queryClient = useQueryClient();
	const reviewOptions = getReviewOptions({ path: { workspaceSlug, reviewId } });
	const reviewQuery = useQuery({
		...reviewOptions,
		refetchOnMount: ({ state: { data } }) => (hasFailures(data) ? "always" : true),
		retry: retryQuery,
		refetchInterval: ({ state: { data } }) => {
			const interval = callInterval(data);
			if (interval !== false) {
				return interval;
			}
			return feedbackPending(data?.feedbackAfterReview) ? BACKGROUND_POLL_MS : false;
		},
	});
	const checksOptions = listReviewFeedbackChecksOptions({ path: { workspaceSlug, reviewId } });
	const checksQuery = useQuery({ ...checksOptions, retry: retryQuery });
	const coverageOptions = getReviewFileCoverageOptions({ path: { workspaceSlug, reviewId } });
	const coverageQuery = useQuery({ ...coverageOptions, retry: retryQuery });
	const traceOptions = getReviewTraceOptions({ path: { workspaceSlug, reviewId } });
	const hasObservations = reviewQuery.data !== undefined && reviewQuery.data.results !== null;
	const traceQuery = useQuery({
		...traceOptions,
		queryFn: hasObservations ? traceOptions.queryFn : skipToken,
		retry: retryQuery,
	});
	const callsOptions = listReviewCallsOptions({ path: { workspaceSlug, reviewId } });
	const callsQuery = useQuery({
		...callsOptions,
		retry: retryQuery,
		refetchInterval: callInterval(reviewQuery.data),
	});
	const onWorkOptions = listReviewFeedbackOptions({
		path: { workspaceSlug },
		query: { reviewId, destination: ["ON_WORK"], size: 100 },
	});
	const onWorkQuery = useQuery({
		...onWorkOptions,
		queryFn: (reviewQuery.data?.feedback.withheld ?? 0) > 0 ? onWorkOptions.queryFn : skipToken,
		retry: retryQuery,
	});

	// Refresh checks, coverage and lists after processing finishes; their last polled state can predate the final results.
	// The work's lists include the read of whether a review of it is still active.
	const settled = reviewQuery.data !== undefined && !isMoving(reviewQuery.data);
	useInvalidateOnSettle(reviewId, reviewQuery.data !== undefined && !settled, [
		checksOptions.queryKey,
		coverageOptions.queryKey,
		callsOptions.queryKey,
		traceOptions.queryKey,
		onWorkOptions.queryKey,
		getReviewTabCountsQueryKey({ path: { workspaceSlug } }),
		listReviewsQueryKey({ path: { workspaceSlug }, query: { reviewId } }),
		listReviewsQueryKey({ path: { workspaceSlug }, query: { itemId: reviewQuery.data?.item.id } }),
	]);

	useQueryReadRefusal(reviewOptions.queryKey, reviewQuery.isError, reviewQuery.error);
	useQueryReadRefusal(checksOptions.queryKey, checksQuery.isError, checksQuery.error);
	useQueryReadRefusal(coverageOptions.queryKey, coverageQuery.isError, coverageQuery.error);
	useQueryReadRefusal(traceOptions.queryKey, traceQuery.isError, traceQuery.error);
	useQueryReadRefusal(callsOptions.queryKey, callsQuery.isError, callsQuery.error);
	useQueryReadRefusal(onWorkOptions.queryKey, onWorkQuery.isError, onWorkQuery.error);

	// The trace costs as much as the review itself, so the page does not repeat it. The review shows its observations as
	// soon as it ends, while its processing can still go on, so the trace that describes them is read at that end too.
	useInvalidateOnSettle(
		reviewId,
		reviewQuery.data !== undefined && isActiveReview(reviewQuery.data.status),
		[traceOptions.queryKey],
	);

	// Content can end while the review is open. The parts read before that end must not outlive it.
	const contentShown = reviewQuery.data?.contentState === "SHOWN";
	const contentEnded = reviewQuery.data !== undefined && !contentShown;
	useInvalidateOnSettle(reviewId, contentShown, [
		checksOptions.queryKey,
		coverageOptions.queryKey,
		callsOptions.queryKey,
	]);

	// Cancellation returns a summary, so refresh detail rather than treating that answer as complete.
	const cancelReview = useMutation({
		...cancelReviewMutation(),
		onSuccess: () => {
			void invalidateWorkspaceReads(queryClient, workspaceSlug, PRACTICE_REVIEW_READS);
			toast.success("Review canceled");
		},
		onError: (error) =>
			toast.error("We could not cancel the review", {
				description: problemDetailOf(error, "Try again in a moment."),
			}),
	});

	return {
		review: lastReadState(reviewQuery, (review) => {
			// A previous read cannot establish that the reader can still open a call.
			if (
				hasFailures(review) &&
				(!reviewQuery.isFetchedAfterMount || reviewQuery.failureCount > 0 || reviewQuery.isError)
			) {
				return {
					status: "ready" as const,
					review: {
						...review,
						practices: review.practices.map(({ failures: _, ...practice }) => practice),
					},
				};
			}
			return { status: "ready" as const, review };
		}),
		refreshFailure: combineReadFailures(
			[reviewQuery, checksQuery, coverageQuery, traceQuery, callsQuery].filter(keepsLastRead),
		),
		feedbackChecks: lastReadState(checksQuery, (checks) => ({
			status: "ready" as const,
			checks: contentEnded ? [] : checks,
		})),
		coverage: contentEnded
			? undefined
			: lastReadState(coverageQuery, (coverage) => ({ status: "ready" as const, coverage })),
		calls: lastReadState(callsQuery, (journal) => {
			const reviewContent = reviewQuery.data?.contentState;
			if (journal.reviewId !== reviewId) {
				return { status: "loading" as const };
			}
			return {
				status: "ready" as const,
				journal:
					reviewContent !== undefined && reviewContent !== "SHOWN"
						? { ...journal, contentState: reviewContent, calls: [], workflows: [] }
						: journal,
			};
		}),
		trace: hasObservations
			? lastReadState(traceQuery, (trace) => ({ status: "ready" as const, trace }))
			: undefined,
		// The sentence speaks for all of the feedback, so a page that does not hold all of it says nothing.
		nothingPosted:
			contentShown && onWorkQuery.data?.totalPages === 1
				? nothingPostedSentence(onWorkQuery.data.content)
				: undefined,
		cancellation: {
			onCancel: () => cancelReview.mutate({ path: { workspaceSlug, reviewId } }),
			pending: cancelReview.isPending,
		},
	};
}
