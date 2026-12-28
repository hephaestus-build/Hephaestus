import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useEffect } from "react";

import {
	cancelReviewMutation,
	getMyReviewOptions,
	getPracticeDefinitionOptionsOptions,
	getItemTraceOptions,
	getOwnResultOptions,
	getReviewOptions,
	getReviewResultOptions,
	getReviewFileCoverageOptions,
	getReviewStepOptions,
	getReviewTraceOptions,
	getWorkPageOptions,
	getWorkPageInfiniteOptions,
	listReviewStepsOptions,
	listMyReviewStepsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { FollowedItemTrace, ResultDetail, ReviewDetail } from "@/api/types.gen";
import { PRACTICE_REVIEW_READS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { reviewRefetchInterval } from "@/areas/reviews/hooks/review-refetch-interval";
import { useResultController } from "@/areas/reviews/hooks/use-result-controller";
import { ReviewResultDetails } from "@/areas/reviews/profile/ReviewResultRow";
import type { CaseResult, ReviewCaseContext } from "@/areas/reviews/review-page/review-case-model";
import { ReviewCaseFacts } from "@/areas/reviews/review-page/ReviewCaseFacts";
import { QuotedChanges } from "@/areas/reviews/review-page/ReviewComparison";
import { ReviewEvidenceSlot } from "@/areas/reviews/review-page/ReviewEvidenceSlot";
import { feedbackSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { panelState, readRetry } from "@/lib/panel-state";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface ReviewAddress {
	workspaceSlug: string;
	reviewId: string;
}
const PRIVATE_READ = { gcTime: 0, staleTime: 0 } as const;

/** Every read of the shared review address follows either the own or the staff contract. */
export function useReviewPageReads(
	path: ReviewAddress,
	member: boolean,
	admin: boolean,
	staff: boolean,
) {
	const adminOptions = getReviewOptions({ path, ...inlinePasskey });
	const adminQuery = useQuery({
		...adminOptions,
		...PRIVATE_READ,
		enabled: admin,
		refetchInterval: reviewRefetchInterval((data: ReviewDetail) => isActiveReview(data.status)),
	});
	useQueryReadRefusal(adminOptions.queryKey, adminQuery.isError, adminQuery.error);
	const readOwn =
		member &&
		(!admin || (adminQuery.isError && isProblemType(adminQuery.error, "passkey-required")));
	const ownOptions = getMyReviewOptions({ path });
	const ownQuery = useQuery({
		...ownOptions,
		...PRIVATE_READ,
		enabled: readOwn,
		refetchInterval: reviewRefetchInterval((data: FollowedItemTrace) =>
			isActiveReview(data.live.status),
		),
	});
	useQueryReadRefusal(ownOptions.queryKey, ownQuery.isError, ownQuery.error);

	const staffDetail =
		admin &&
		staff &&
		adminQuery.isSuccess &&
		adminQuery.data.kind !== "SCAN" &&
		adminQuery.data.contentState === "SHOWN" &&
		adminQuery.data.audience !== "PERSONAL";
	const polling = staffDetail && isActiveReview(adminQuery.data.status);
	const personalItem =
		staff && adminQuery.data?.audience === "PERSONAL" && adminQuery.data.contentState === "SHOWN"
			? adminQuery.data.item.id
			: undefined;
	const workOptions = getWorkPageOptions({
		path: { workspaceSlug: path.workspaceSlug, itemId: personalItem ?? "" },
		query: { size: 1 },
	});
	const work = useQuery({ ...workOptions, ...PRIVATE_READ, enabled: personalItem !== undefined });
	const traceOptions = getReviewTraceOptions({ path, ...inlinePasskey });
	const trace = useQuery({
		...traceOptions,
		...PRIVATE_READ,
		enabled: staffDetail,
		refetchInterval: polling ? 4000 : false,
	});
	const coverageOptions = getReviewFileCoverageOptions({ path, ...inlinePasskey });
	const coverage = useQuery({ ...coverageOptions, ...PRIVATE_READ, enabled: staffDetail });
	useQueryReadRefusal(coverageOptions.queryKey, coverage.isError, coverage.error);
	const startedBy = adminQuery.data?.contentState === "SHOWN" ? adminQuery.data.startedBy : null;
	const eventOptions = useQuery({
		...getPracticeDefinitionOptionsOptions({ path: { workspaceSlug: path.workspaceSlug } }),
		enabled: staff && startedBy !== null,
	});
	const trigger = eventOptions.data?.itemTypes
		.flatMap((type) => type.events)
		.find((event) => event.name === startedBy?.name);
	const stepOptions = listReviewStepsOptions({ path, ...inlinePasskey });
	const steps = useQuery({
		...stepOptions,
		...PRIVATE_READ,
		enabled: staffDetail,
		refetchInterval: polling ? 4000 : false,
	});
	useQueryReadRefusal(traceOptions.queryKey, trace.isError, trace.error);
	useQueryReadRefusal(stepOptions.queryKey, steps.isError, steps.error);
	const client = useQueryClient();
	const cancel = useMutation({
		...cancelReviewMutation(inlinePasskey),
		onSuccess: async () =>
			invalidateWorkspaceReads(client, path.workspaceSlug, PRACTICE_REVIEW_READS),
		onError: (error) =>
			toast.error("We could not cancel the review", {
				description: problemDetailOf(error, "Try again in a moment."),
			}),
	});
	return {
		startedBy:
			startedBy === null ? undefined : `Started by ${trigger?.label ?? "an event on the work"}`,
		fileCount: staffDetail && coverage.data !== undefined ? coverage.data.fileCount : null,
		author: personalItem !== undefined && work.isSuccess ? work.data.author : undefined,
		own: readOwn
			? panelState(ownQuery, (data) => ({ status: "ready" as const, data }))
			: { status: "loading" as const },
		admin: panelState(adminQuery, (data) => ({ status: "ready" as const, data })),
		trace: staffDetail
			? panelState(trace, (data) => ({ status: "ready" as const, data }))
			: undefined,
		steps: staffDetail
			? panelState(steps, (data) => ({ status: "ready" as const, data }))
			: undefined,
		cancel: { pending: cancel.isPending, onCancel: () => cancel.mutate({ path }) },
	};
}

export function OwnResultRead({
	workspaceSlug,
	resultId,
	itemId,
	context,
	resultContext,
}: {
	workspaceSlug: string;
	resultId: string;
	itemId: string;
	context: ReviewCaseContext | undefined;
	resultContext: CaseResult["context"];
}) {
	const options = getOwnResultOptions({ path: { workspaceSlug, resultId } });
	const query = useQuery({ ...options, ...PRIVATE_READ });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	if (query.isError) {
		return (
			<QueryErrorAlert
				error={query.error}
				title="We could not load the result"
				{...readRetry(query)}
			/>
		);
	}
	if (query.isPending) {
		return <Skeleton className="h-16 w-full" aria-label="Loading result" aria-busy="true" />;
	}
	const detail = query.data;
	return (
		<>
			<section aria-labelledby="own-case-evidence" className="min-w-0 space-y-3 max-xl:order-last">
				<h2 id="own-case-evidence" className="text-base font-semibold">
					Evidence
				</h2>
				<ReviewEvidenceSlot
					work={detail.item}
					citations={[
						...(detail.evidence?.citations ?? []),
						...detail.problems.flatMap((problem) => problem.citations),
					]}
					summary={detail.summary}
					met={detail.outcome === "MET"}
					placeFacts={resultContext?.places}
					reason={detail.explanation}
				/>
			</section>
			<section
				aria-labelledby="own-case-result"
				className="min-w-0 space-y-3"
				id={`result-${resultId}`}
			>
				<h2 id="own-case-result" className="text-base font-semibold">
					Result
				</h2>
				{detail.practiceVersionNumber !== null && (
					<p className="text-muted-foreground">Practice version {detail.practiceVersionNumber}</p>
				)}
				{resultContext?.subject !== undefined && <p>{resultContext.subject.name}</p>}
				<ReviewCaseFacts
					facts={context?.practiceFacts?.[detail.practiceSlug]}
					reads={detail.coverage?.reads}
					failedReads={detail.coverage?.failedReads}
				/>
				<ReviewResultDetails
					result={detail}
					showHistory={false}
					showQuotes={false}
					renderFeedback={(pieces) => (
						<ul className="space-y-2">
							{pieces.map((piece) => (
								<li key={piece.id}>
									<InlineLink
										render={
											<Link
												to="/w/$workspaceSlug/work/$itemId"
												params={{ workspaceSlug, itemId }}
												search={{ feedback: piece.id }}
											/>
										}
									>
										Open feedback
									</InlineLink>
								</li>
							))}
						</ul>
					)}
				/>
			</section>
		</>
	);
}

export function useCaseResult(workspaceSlug: string, resultId: string) {
	return useResultController(workspaceSlug, resultId, true);
}

export function TraceEntryRead({ path }: { path: ReviewAddress & { stepId: string } }) {
	const options = getReviewStepOptions({ path, ...inlinePasskey });
	const query = useQuery({ ...options, ...PRIVATE_READ });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	if (query.isError) {
		return (
			<QueryErrorAlert
				error={query.error}
				title="We could not load the trace entry"
				{...readRetry(query)}
			/>
		);
	}
	if (query.isPending) {
		return <Skeleton className="h-12 w-full" aria-label="Loading trace entry" aria-busy="true" />;
	}
	const { loopKey, output, error, step } = query.data;
	const prompt: unknown = Reflect.get(query.data, "prompt");
	if (step.contents !== "STORED") {
		return <p className="text-muted-foreground">The trace entry is unavailable.</p>;
	}
	return (
		<div className="space-y-2 pb-2">
			{loopKey !== null && <p className="wrap-anywhere">{loopKey}</p>}
			{error !== null && <p className="wrap-anywhere">{error}</p>}
			{typeof prompt === "string" && (
				<div className="space-y-1">
					<p className="font-medium">Prompt</p>
					<pre className="max-h-96 overflow-auto rounded-md bg-muted p-3 wrap-anywhere whitespace-pre-wrap">
						{prompt}
					</pre>
				</div>
			)}
			{output !== null && (
				<div className="space-y-1">
					<p className="font-medium">Answer</p>
					<pre className="max-h-96 overflow-auto rounded-md bg-muted p-3 wrap-anywhere whitespace-pre-wrap">
						{typeof output === "string" ? output : JSON.stringify(output, null, 2)}
					</pre>
				</div>
			)}
		</div>
	);
}

export function OwnReviewFeedback({
	review,
	onlyPrivate = false,
}: {
	review: FollowedItemTrace["review"];
	onlyPrivate?: boolean;
}) {
	const messages = (["work", "personal"] as const)
		.filter((destination) => !onlyPrivate || destination === "personal")
		.map((destination) => feedbackSentence(review.feedbackAfterReview, destination))
		.filter((message) => message !== undefined);
	if (messages.length === 0) {
		return <p>No feedback decision was recorded for this review.</p>;
	}
	return (
		<ul className="space-y-1 text-sm">
			{messages.map((message) => (
				<li key={message}>{message}</li>
			))}
		</ul>
	);
}

export function useReviewChanges(
	path: ReviewAddress,
	itemId: string,
	own: boolean,
	staff: boolean,
) {
	const address = { workspaceSlug: path.workspaceSlug, itemId };
	const ownOptions = getWorkPageInfiniteOptions({ path: address, query: { size: 50 } });
	const staffOptions = getItemTraceOptions({ path: address, ...inlinePasskey });
	const profile = useInfiniteQuery({
		...ownOptions,
		...PRIVATE_READ,
		enabled: own,
		initialPageParam: 0,
		getNextPageParam: ({ reviews }) =>
			reviews.page + 1 < reviews.totalPages ? reviews.page + 1 : undefined,
	});
	const pages = profile.data?.pages ?? [];
	const history = pages.flatMap((page) => page.reviews.content);
	const current = history.find((row) => row.review.id === path.reviewId);
	const needsEarlier =
		own &&
		profile.hasNextPage &&
		(current === undefined ||
			!history.some((row) => row.review.createdAt < current.review.createdAt));
	const { fetchNextPage, isFetching, isError } = profile;
	useEffect(() => {
		if (needsEarlier && !isFetching && !isError) {
			void fetchNextPage();
		}
	}, [needsEarlier, isFetching, isError, fetchNextPage]);
	const trace = useQuery({ ...staffOptions, ...PRIVATE_READ, enabled: staff && !own });
	useQueryReadRefusal(ownOptions.queryKey, profile.isError, profile.error);
	useQueryReadRefusal(staffOptions.queryKey, trace.isError, trace.error);
	if (own) {
		if (needsEarlier && !isError) {
			return { status: "loading" as const };
		}
		return panelState(profile, () => ({
			status: "ready" as const,
			reviews: history.map(({ review, results }) => ({ review, results })),
		}));
	}
	return panelState(trace, (data) => ({
		status: "ready" as const,
		reviews: data.reviews.map((review) => ({ review, results: undefined })),
	}));
}

export function useOwnReviewSteps(path: ReviewAddress, itemId: string, active: boolean) {
	const options = listMyReviewStepsOptions({ path, query: { itemId } });
	const query = useQuery({ ...options, ...PRIVATE_READ, refetchInterval: active ? 4000 : false });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return panelState(query, (data) => ({ status: "ready" as const, data }));
}

export function usePreviousReviewTrace(
	workspaceSlug: string,
	reviewId: string | undefined,
	staff: boolean,
) {
	const options = getReviewTraceOptions({
		path: { workspaceSlug, reviewId: reviewId ?? "" },
		...inlinePasskey,
	});
	const query = useQuery({ ...options, ...PRIVATE_READ, enabled: staff && reviewId !== undefined });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return query;
}

export function ReviewQuoteComparison({
	workspaceSlug,
	before,
	after,
	staff,
}: {
	workspaceSlug: string;
	before: string | undefined;
	after: string | undefined;
	staff: boolean;
}) {
	const prior = useQuotedResult(workspaceSlug, before, staff);
	const current = useQuotedResult(workspaceSlug, after, staff);
	if (prior?.isError === true || current?.isError === true) {
		return <p>Some quoted passages are unavailable.</p>;
	}
	if (prior?.isPending === true || current?.isPending === true) {
		return (
			<Skeleton className="h-20 w-full" aria-label="Loading quoted passages" aria-busy="true" />
		);
	}
	return (
		<QuotedChanges before={resultCitations(prior?.data)} after={resultCitations(current?.data)} />
	);
}

function useQuotedResult(workspaceSlug: string, resultId: string | undefined, staff: boolean) {
	const path = { workspaceSlug, resultId: resultId ?? "" };
	const staffOptions = getReviewResultOptions({ path, ...inlinePasskey });
	const ownOptions = getOwnResultOptions({ path });
	const staffQuery = useQuery({
		...staffOptions,
		...PRIVATE_READ,
		enabled: staff && resultId !== undefined,
	});
	const ownQuery = useQuery({
		...ownOptions,
		...PRIVATE_READ,
		enabled: !staff && resultId !== undefined,
	});
	useQueryReadRefusal(staffOptions.queryKey, staffQuery.isError, staffQuery.error);
	useQueryReadRefusal(ownOptions.queryKey, ownQuery.isError, ownQuery.error);
	if (resultId === undefined) {
		return;
	}
	return staff ? staffQuery : ownQuery;
}

function resultCitations(result: Pick<ResultDetail, "evidence" | "problems"> | undefined) {
	return result === undefined
		? []
		: [
				...(result.evidence?.citations ?? []),
				...result.problems.flatMap(({ citations }) => citations),
			];
}
