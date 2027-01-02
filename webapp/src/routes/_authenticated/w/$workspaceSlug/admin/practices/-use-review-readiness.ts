import { useQuery, type UseQueryResult } from "@tanstack/react-query";

import type { ListModelAssignmentsResponse } from "@/api/types.gen";
import { workspaceDetailsOptions } from "@/modules/organizations/workspaces/workspace-cache";
import {
	availableReviewBinding,
	type ReviewModelState,
	type ReviewReadinessState,
} from "@/modules/reviews/triggers/review-readiness";

/**
 * Whether practice reviews can run in the workspace: switched on, and a review model ready.
 * Undefined until the workspace is in.
 */
export function useReviewReadiness(
	workspaceSlug: string,
	bindingsQuery: UseQueryResult<ListModelAssignmentsResponse, unknown>,
): ReviewReadinessState | undefined {
	const workspaceQuery = useQuery(workspaceDetailsOptions(workspaceSlug));
	return (
		workspaceQuery.data && {
			enabled: workspaceQuery.data.practicesEnabled,
			model: reviewModelOf(bindingsQuery),
		}
	);
}

/** The review model's readiness, read off the workspace's model assignments. */
export function reviewModelOf(
	bindingsQuery: UseQueryResult<ListModelAssignmentsResponse, unknown>,
): ReviewModelState {
	if (bindingsQuery.isPending) {
		return { status: "loading" };
	}
	if (bindingsQuery.isError) {
		return { status: "error" };
	}
	return { status: "ready", binding: availableReviewBinding(bindingsQuery.data) };
}
