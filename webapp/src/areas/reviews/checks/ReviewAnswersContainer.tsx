import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import {
	decideReviewDisputeMutation,
	disputeReviewAnswerMutation,
	getReviewAnswersOptions,
	getReviewAnswersQueryKey,
	withdrawReviewDisputeMutation,
} from "@/api/@tanstack/react-query.gen";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { practiceLevel } from "@/domain/navigation/practice-profile-address";
import { problemDetailOf, problemIsRetryable, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";
import { ReviewAnswers } from "./ReviewAnswers";

interface ReviewAnswersContainerProps {
	workspaceSlug: string;
	reviewId: string;
	/** Whether the reader is an admin of the workspace, who decides a dispute. */
	isAdmin: boolean;
}

/**
 * The answers of a review that asked questions. A review that asked none shows nothing here, and
 * neither does one of work that the reader cannot open.
 */
export function ReviewAnswersContainer({
	workspaceSlug,
	reviewId,
	isAdmin,
}: ReviewAnswersContainerProps) {
	const client = useQueryClient();
	const path = { workspaceSlug, reviewId };
	// An answer holds quotes from the work.
	const answers = useEvidenceRead(getReviewAnswersOptions({ path }));
	const readAgain = async () =>
		client.invalidateQueries({ queryKey: getReviewAnswersQueryKey({ path }) });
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
		return problemStatusOf(answers.error) === 404 ? null : (
			<QueryErrorAlert
				{...answers}
				className="mt-8 max-w-3xl"
				title="We could not load the answers of this review"
			/>
		);
	}
	if (
		answers.status === "loading" ||
		(answers.data.criteria.length === 0 && answers.data.findings.length === 0)
	) {
		return null;
	}
	return (
		<div className="mt-8 max-w-3xl">
			<ReviewAnswers
				answers={answers.data}
				practiceLink={(slug) => (
					<Link
						to="/w/$workspaceSlug/practices"
						params={{ workspaceSlug }}
						search={detailSearch(practiceLevel(slug))}
					/>
				)}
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
