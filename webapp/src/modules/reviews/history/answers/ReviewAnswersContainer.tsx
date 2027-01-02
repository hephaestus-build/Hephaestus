import { useMutation, useQueryClient } from "@tanstack/react-query";
import type { ReactElement } from "react";

import {
	decideReviewDisputeMutation,
	disputeReviewAnswerMutation,
	getReviewAnswersOptions,
	getReviewAnswersQueryKey,
	getReviewComparisonOptions,
	getReviewComparisonQueryKey,
	withdrawReviewDisputeMutation,
} from "@/api/@tanstack/react-query.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { problemDetailOf, problemIsRetryable, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";
import { ReviewAnswers, type ReviewAnswersProps } from "./ReviewAnswers";
import { ReviewComparison } from "./ReviewComparison";

const CLOSED_WORK = "Only people who can open this work can read the answers.";

interface ReviewAnswersContainerProps extends Pick<ReviewAnswersProps, "practiceLink"> {
	workspaceSlug: string;
	reviewId: string;
	/** Whether the reader is an admin of the workspace, who decides a dispute. */
	isAdmin: boolean;
	/** Says why no answers show where the review itself does, as in the admin sheet. */
	explainClosedWork?: boolean;
	/** Shown in place of answers when the reader can read none. */
	fallback?: ReactElement;
}

/**
 * The answers of a review that asked questions. A review that asked none shows nothing here, and
 * neither does one of work that the reader cannot open.
 */
export function ReviewAnswersContainer({
	workspaceSlug,
	reviewId,
	isAdmin,
	explainClosedWork = false,
	fallback,
	practiceLink,
}: ReviewAnswersContainerProps) {
	const client = useQueryClient();
	const path = { workspaceSlug, reviewId };
	// An answer holds quotes from the work.
	const answers = useEvidenceRead(getReviewAnswersOptions({ path }));
	const comparison = useEvidenceRead(getReviewComparisonOptions({ path }));
	const readAgain = async () =>
		Promise.all([
			client.invalidateQueries({ queryKey: getReviewAnswersQueryKey({ path }) }),
			client.invalidateQueries({ queryKey: getReviewComparisonQueryKey({ path }) }),
		]);
	const settled = {
		onSuccess: readAgain,
		onError: (error: unknown) => {
			toast.error("We could not save this", { description: problemDetailOf(error) });
			// A refused write says that the answer or the Finding changed, or that the reader lost access.
			if (!problemIsRetryable(error)) {
				void readAgain();
			}
		},
	};
	const dispute = useMutation({ ...disputeReviewAnswerMutation(), ...settled });
	const withdraw = useMutation({ ...withdrawReviewDisputeMutation(), ...settled });
	const decide = useMutation({ ...decideReviewDisputeMutation(), ...settled });

	if (answers.status === "error") {
		if (problemStatusOf(answers.error) === 404) {
			return explainClosedWork ? (
				<p className="text-sm text-muted-foreground">{CLOSED_WORK}</p>
			) : (
				fallback
			);
		}
		return (
			<QueryErrorAlert
				{...answers}
				className="mt-8 max-w-3xl"
				title="We could not load the answers of this review"
			/>
		);
	}
	// The comparison stands above the answers, so it must not push them down when it arrives later.
	if (answers.status === "loading" || comparison.status === "loading") {
		return null;
	}
	if (answers.data.criteria.length === 0 && answers.data.findings.length === 0) {
		return fallback;
	}
	return (
		<div className="mt-8 flex max-w-3xl flex-col gap-6">
			{comparison.status === "ready" && (
				<ReviewComparison answers={answers.data} comparison={comparison.data} />
			)}
			{/* A test run is compared with nothing: the server has no comparison for it. */}
			{comparison.status === "error" && problemStatusOf(comparison.error) !== 404 && (
				<QueryErrorAlert
					{...comparison}
					title="We could not load what changed since the review before"
				/>
			)}
			<ReviewAnswers
				answers={answers.data}
				practiceLink={practiceLink}
				onDispute={async (body) => dispute.mutateAsync({ path: { workspaceSlug }, body })}
				onWithdraw={async (disputeId) =>
					withdraw.mutateAsync({ path: { workspaceSlug, disputeId } })
				}
				onDecide={
					isAdmin
						? async (disputeId, body) =>
								decide.mutateAsync({ path: { workspaceSlug, disputeId }, body })
						: undefined
				}
			/>
		</div>
	);
}
