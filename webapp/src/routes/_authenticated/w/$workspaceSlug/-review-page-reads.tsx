import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import {
	cancelReviewMutation,
	getMyReviewOptions,
	getOwnResultOptions,
	getReviewOptions,
	getReviewStepOptions,
	getReviewTraceOptions,
	getWorkPageOptions,
	listReviewStepsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { FollowedItemTrace, ReviewDetail, ReviewStep } from "@/api/types.gen";
import { ResultEvidence } from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { ResultMarkActions } from "@/areas/reviews/admin/practice-reviews/ResultLevel";
import { PRACTICE_REVIEW_READS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { costText } from "@/areas/reviews/admin/practice-reviews/review-usage";
import { reviewRefetchInterval } from "@/areas/reviews/hooks/review-refetch-interval";
import { useResultController } from "@/areas/reviews/hooks/use-result-controller";
import { ProblemList } from "@/areas/reviews/practice-problems/ProblemList";
import { ReviewResultDetails } from "@/areas/reviews/profile/ReviewResultRow";
import { ReviewRunTrace, type ReviewTracePhase } from "@/areas/reviews/review-page/ReviewRunTrace";
import { feedbackSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { durationBetween } from "@/lib/dates";
import { panelState, readRetry } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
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
	const ownOptions = getMyReviewOptions({ path });
	const ownQuery = useQuery({
		...ownOptions,
		...PRIVATE_READ,
		enabled: member,
		refetchInterval: reviewRefetchInterval((data: FollowedItemTrace) =>
			isActiveReview(data.live.status),
		),
	});
	useQueryReadRefusal(ownOptions.queryKey, ownQuery.isError, ownQuery.error);

	const adminOptions = getReviewOptions({ path, ...inlinePasskey });
	const adminQuery = useQuery({
		...adminOptions,
		...PRIVATE_READ,
		enabled: admin,
		refetchInterval: reviewRefetchInterval((data: ReviewDetail) => isActiveReview(data.status)),
	});
	useQueryReadRefusal(adminOptions.queryKey, adminQuery.isError, adminQuery.error);
	const staffDetail =
		admin &&
		staff &&
		adminQuery.isSuccess &&
		adminQuery.data.contentState === "SHOWN" &&
		adminQuery.data.audience.kind !== "PERSONAL";
	const polling = staffDetail && isActiveReview(adminQuery.data.status);
	const personalItem =
		staff &&
		adminQuery.data?.audience.kind === "PERSONAL" &&
		adminQuery.data.contentState === "SHOWN"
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
		author: personalItem !== undefined && work.isSuccess ? work.data.author : undefined,
		own: panelState(ownQuery, (data) => ({ status: "ready" as const, data })),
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
}: {
	workspaceSlug: string;
	resultId: string;
	itemId: string;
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
	return (
		<div className="space-y-3">
			{query.data.practiceVersionNumber !== null && (
				<p className="text-sm text-muted-foreground">
					Reviewed with version {query.data.practiceVersionNumber}
				</p>
			)}
			<ReviewResultDetails
				result={query.data}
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
		</div>
	);
}

export function StaffResultRead({
	workspaceSlug,
	resultId,
}: {
	workspaceSlug: string;
	resultId: string;
}) {
	const { result, marks } = useResultController(workspaceSlug, resultId, true);
	if (result.status === "error") {
		return <QueryErrorAlert {...result} title="We could not load the result" />;
	}
	if (result.status === "loading") {
		return <Skeleton className="h-16 w-full" aria-label="Loading result" aria-busy="true" />;
	}
	const detail = result.result;
	return (
		<div className="space-y-3">
			{detail.problems.length > 0 && <ProblemList problems={detail.problems} />}
			<ResultEvidence citations={detail.evidence?.citations ?? []} hidden={detail.evidenceHidden} />
			<div className="flex flex-wrap gap-2">
				<ResultMarkActions result={detail} marks={marks} />
			</div>
		</div>
	);
}

/** Maps the stored workflow events to phases and trace entries. */
export function ReviewTraceRead({
	path,
	review,
	steps,
}: {
	path: ReviewAddress;
	review: ReviewDetail;
	steps: ReviewStep[];
}) {
	const phases = new Map<string, ReviewTracePhase>();
	for (const step of steps) {
		if (step.kind !== "AGENT") {
			continue;
		}
		const id = step.practice?.slug ?? "review";
		const phase = phases.get(id) ?? {
			id,
			label: step.practice?.name ?? "Review workflow",
			entries: [],
		};
		phase.entries.push({
			id: step.id,
			label: step.label ?? step.name,
			state: step.state === "CANCELLED" || step.state === "INTERRUPTED" ? "STOPPED" : step.state,
			startedAt: step.startedAt,
			endedAt: step.endedAt,
			detail:
				step.contents === "STORED" ? (
					<TraceEntryRead path={{ ...path, stepId: step.id }} />
				) : undefined,
		});
		phases.set(id, phase);
	}
	return (
		<ReviewRunTrace
			phases={[...phases.values()]}
			cost={review.cost.costUsd === null ? undefined : costText(review.cost, null)}
			elapsed={
				review.completedAt === null
					? undefined
					: durationBetween(review.createdAt, review.completedAt)
			}
		/>
	);
}

function TraceEntryRead({ path }: { path: ReviewAddress & { stepId: string } }) {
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
	if (step.contents !== "STORED") {
		return <p className="text-muted-foreground">The trace entry is unavailable.</p>;
	}
	return (
		<div className="space-y-2 pb-2">
			{loopKey !== null && <p className="wrap-anywhere">{loopKey}</p>}
			{error !== null && <p className="wrap-anywhere">{error}</p>}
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

export function OwnReviewFeedback({ review }: { review: FollowedItemTrace["review"] }) {
	if (review.feedbackAfterReview === undefined) {
		return null;
	}
	return (
		<ul className="space-y-1 text-sm">
			{(["work", "personal"] as const).map((destination) => (
				<li key={destination}>{feedbackSentence(review.feedbackAfterReview, destination)}</li>
			))}
		</ul>
	);
}
