import {
	type InfiniteData,
	type QueryClient,
	type QueryKey,
	useMutation,
	useQueryClient,
} from "@tanstack/react-query";

import {
	getTeamReviewQueryKey,
	listTeamVersionsInfiniteQueryKey,
	withdrawTeamVersionMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	CursorPageDtoTeamVersion,
	ReviewDetail,
	WithdrawTeamVersionData,
	WithdrawTeamVersionError,
	WithdrawTeamVersionResponse,
} from "@/api/types.gen";
import type { WithdrawVersionError } from "@/areas/workspaces/team-place/WithdrawTeamVersion";
import { problemStatusOf } from "@/lib/problem-detail";
import {
	removeWorkspaceReads,
	resetWorkspaceReads,
} from "@/runtime/tanstack-query/invalidate-workspace-reads";

import {
	isNotFound,
	TEAM_REVIEW_PAGE_SIZE,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

/** The reads that can hold content of a withdrawn version: itself, its reviews, and a comparison of a later one with it. */
const VERSION_CONTENT: ReadonlySet<string> = new Set([
	"getTeamReview",
	"getTeamReviewFileCoverage",
	"listTeamReviewResults",
	"compareTeamReview",
	"getTeamDiscussion",
	"listTeamDecisions",
	"getTeamVersion",
]);

/** The team's reviews and versions by title, which is content of the version too. */
const TITLE_LISTS: ReadonlySet<string> = new Set(["listTeamReviews", "listTeamVersions"]);

/**
 * Takes the version's content off the page and out of the cache. `end` first marks the version as ended in the read
 * that the page shows it from, and not by a new read, so the page says "Evidence no longer available" at once, and
 * no failed read can take that back. That read stays, and everything else that can hold the content goes.
 */
async function dropWithdrawnContent(
	queryClient: QueryClient,
	workspaceSlug: string,
	shown: QueryKey,
	end: () => void,
) {
	// A read that started before the withdrawal would bring the content back.
	await queryClient.cancelQueries({ queryKey: shown });
	end();
	removeWorkspaceReads(queryClient, workspaceSlug, VERSION_CONTENT, shown);
	void resetWorkspaceReads(queryClient, workspaceSlug, TITLE_LISTS, shown);
}

/** On the review page a 404 never reaches the button: the page shows its not-found view. */
function withdrawErrorOf(error: unknown): WithdrawVersionError {
	const status = problemStatusOf(error);
	if (status === 409) {
		return "BUSY";
	}
	return status === 403 || status === 404 ? "REFUSED" : "FAILED";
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
		onSuccess: async (_withdrawn, { path, reviewId: sentFrom }) => {
			const shown = getTeamReviewQueryKey({
				path: { workspaceSlug: path.workspaceSlug, reviewId: sentFrom },
			});
			await dropWithdrawnContent(queryClient, path.workspaceSlug, shown, () => {
				queryClient.setQueryData<ReviewDetail>(
					shown,
					(review) =>
						review && {
							...review,
							contentState: "UNAVAILABLE",
							item: { ...review.item, title: undefined },
						},
				);
			});
		},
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

/**
 * Withdraws one version from the team's list of versions, which the list shows as ended at once. Each row has its own
 * request, so no answer hides another one. A refusal reads the list again: a reader who lost the team gets the page's
 * not-found view from that read.
 */
export function useWithdrawListedVersion(
	workspaceSlug: string,
	teamProjectId: string,
	versionId: string,
) {
	const queryClient = useQueryClient();
	const versions = teamVersionsKey(workspaceSlug, teamProjectId);
	const withdrawal = useMutation({
		...withdrawTeamVersionMutation(),
		onSuccess: async () =>
			dropWithdrawnContent(queryClient, workspaceSlug, versions, () => {
				queryClient.setQueryData<InfiniteData<CursorPageDtoTeamVersion>>(
					versions,
					(list) =>
						list && {
							...list,
							pages: list.pages.map((page) => ({
								...page,
								content: page.content.map((version) =>
									version.versionId === versionId
										? { ...version, available: false, title: undefined }
										: version,
								),
							})),
						},
				);
			}),
		onError: (error) => {
			if (isNotFound(error)) {
				void queryClient.invalidateQueries({ queryKey: versions });
			}
		},
	});
	return {
		send: () => withdrawal.mutate({ path: { workspaceSlug, teamProjectId, versionId } }),
		pending: withdrawal.isPending,
		error: withdrawal.isError ? withdrawErrorOf(withdrawal.error) : undefined,
	};
}

/** The one read of the team's versions, which the team's page and a withdrawal share. */
export function teamVersionsKey(workspaceSlug: string, teamProjectId: string) {
	return listTeamVersionsInfiniteQueryKey({
		path: { workspaceSlug, teamProjectId },
		query: { size: TEAM_REVIEW_PAGE_SIZE },
	});
}
