import { type QueryClient, useMutation, useQueryClient } from "@tanstack/react-query";

import {
	getTeamReviewQueryKey,
	withdrawTeamVersionMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	ReviewDetail,
	WithdrawTeamVersionData,
	WithdrawTeamVersionError,
	WithdrawTeamVersionResponse,
} from "@/api/types.gen";
import type { WithdrawVersionError } from "@/components/team-place/WithdrawTeamVersion";
import { problemStatusOf } from "@/lib/problem-detail";
import {
	removeWorkspaceReads,
	resetWorkspaceReads,
} from "@/runtime/tanstack-query/invalidate-workspace-reads";

import { isNotFound } from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

/** The reads that can hold content of a withdrawn version: its own reviews, and a comparison of a later one with it. */
const REVIEW_CONTENT: ReadonlySet<string> = new Set([
	"getTeamReview",
	"getTeamReviewFileCoverage",
	"listTeamReviewResults",
	"compareTeamReview",
	"getTeamDiscussion",
	"listTeamDecisions",
]);

/** The team's reviews by title, which is content of the version too. */
const REVIEW_LISTS: ReadonlySet<string> = new Set(["listTeamReviews"]);

/**
 * Takes the version's content off the page and out of the cache. The review itself becomes unavailable here and not by
 * a read, so the page says "Evidence no longer available" at once, also when the next read fails.
 */
async function dropWithdrawnContent(
	queryClient: QueryClient,
	workspaceSlug: string,
	reviewId: string,
) {
	const shown = getTeamReviewQueryKey({ path: { workspaceSlug, reviewId } });
	// A read that started before the withdrawal would bring the content back.
	await queryClient.cancelQueries({ queryKey: shown });
	queryClient.setQueryData<ReviewDetail>(
		shown,
		(review) =>
			review && {
				...review,
				contentState: "UNAVAILABLE",
				item: { ...review.item, title: undefined },
			},
	);
	removeWorkspaceReads(queryClient, workspaceSlug, REVIEW_CONTENT, shown);
	void queryClient.invalidateQueries({ queryKey: shown });
	void resetWorkspaceReads(queryClient, workspaceSlug, REVIEW_LISTS);
}

/** A 404 never reaches the button: the page shows its not-found view. */
function withdrawErrorOf(error: unknown): WithdrawVersionError {
	const status = problemStatusOf(error);
	if (status === 409) {
		return "BUSY";
	}
	return status === 403 ? "REFUSED" : "FAILED";
}

/**
 * Withdraws the version that a review read. The server answers a version that had already ended like one that this
 * request withdrew, so both look the same here. What a withdrawal answered shows only on the review it was sent from.
 */
export function useWithdrawVersion(workspaceSlug: string, teamProjectId: string, reviewId: string) {
	const queryClient = useQueryClient();
	const withdrawal = useMutation<
		WithdrawTeamVersionResponse,
		WithdrawTeamVersionError,
		Pick<WithdrawTeamVersionData, "path"> & { reviewId: string }
	>({
		// The request ignores `reviewId`: it only travels with the variables.
		...withdrawTeamVersionMutation(),
		onSuccess: async (_withdrawn, { path, reviewId: sentFrom }) =>
			dropWithdrawnContent(queryClient, path.workspaceSlug, sentFrom),
	});
	const failedHere = withdrawal.isError && withdrawal.variables.reviewId === reviewId;
	return {
		send: (versionId: string) =>
			withdrawal.mutate({ reviewId, path: { workspaceSlug, teamProjectId, versionId } }),
		/** One withdrawal at a time, also when it was sent from another review: a second one would hide its answer. */
		pending: withdrawal.isPending,
		error: failedHere ? withdrawErrorOf(withdrawal.error) : undefined,
		/** The last withdrawal answered 404, and this review sent it. */
		refused: failedHere && isNotFound(withdrawal.error),
	};
}
