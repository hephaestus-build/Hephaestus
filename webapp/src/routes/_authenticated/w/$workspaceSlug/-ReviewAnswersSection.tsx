import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import {
	decideReviewDisputeMutation,
	disputeReviewAnswerMutation,
	getReviewAnswersOptions,
	getReviewAnswersQueryKey,
	withdrawReviewDisputeMutation,
} from "@/api/@tanstack/react-query.gen";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { ReviewAnswers } from "@/areas/reviews/checks/ReviewAnswers";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { practiceLevel } from "@/domain/navigation/practice-profile-address";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

interface ReviewAnswersSectionProps {
	workspaceSlug: string;
	reviewId: string;
}

/**
 * The answers of a review that asked questions. A review that asked none shows nothing here, and
 * neither does one of work that the reader cannot open.
 */
export function ReviewAnswersSection({ workspaceSlug, reviewId }: ReviewAnswersSectionProps) {
	const client = useQueryClient();
	const { isAdmin } = useWorkspaceAccess();
	const path = { workspaceSlug, reviewId };
	const answers = useQuery({ ...getReviewAnswersOptions({ path }), retry: false });
	const settled = {
		onSuccess: async () =>
			client.invalidateQueries({ queryKey: getReviewAnswersQueryKey({ path }) }),
		onError: (error: unknown) => {
			toast.error("We could not save this", { description: problemDetailOf(error) });
		},
	};
	const dispute = useMutation({ ...disputeReviewAnswerMutation(), ...settled });
	const withdraw = useMutation({ ...withdrawReviewDisputeMutation(), ...settled });
	const decide = useMutation({ ...decideReviewDisputeMutation(), ...settled });

	if (answers.data === undefined) {
		return answers.isError && problemStatusOf(answers.error) !== 404 ? (
			<QueryErrorAlert
				className="mt-8 max-w-3xl"
				title="We could not load the answers of this review"
				error={answers.error}
				pending={answers.isFetching}
				onRetry={() => {
					void answers.refetch();
				}}
			/>
		) : null;
	}
	if (answers.data.criteria.length === 0 && answers.data.findings.length === 0) {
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
