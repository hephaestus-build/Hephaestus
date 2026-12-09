import { useQuery, type UseQueryResult } from "@tanstack/react-query";

import type { ListModelAssignmentsResponse } from "@tumaet/hephaestus-sdk/generated/types.gen";
import {
	getWorkspaceOptions,
	listModelAssignmentsOptions,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import {
	availableReviewBinding,
	type ReviewModelState,
	type ReviewReadinessState,
} from "@/components/admin/practices/review/review-readiness";

/**
 * Whether practice reviews can run in the workspace: switched on, and a review model ready.
 * Undefined until the workspace is in.
 */
export function useReviewReadiness(workspaceSlug: string): ReviewReadinessState | undefined {
	const workspaceQuery = useQuery({ ...getWorkspaceOptions({ path: { workspaceSlug } }) });
	const bindingsQuery = useQuery({ ...listModelAssignmentsOptions({ path: { workspaceSlug } }) });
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
