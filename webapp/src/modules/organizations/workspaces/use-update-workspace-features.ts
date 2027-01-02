import { useMutation, useQueryClient } from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import { updateFeaturesMutation } from "@/api/@tanstack/react-query.gen";
import type { UpdateWorkspaceFeaturesRequest, Workspace, WorkspaceListItem } from "@/api/types.gen";
import {
	workspaceDetailsOptions,
	workspaceListOptions,
} from "@/modules/organizations/workspaces/workspace-cache";

export interface UpdateWorkspaceFeaturesMessages {
	success: string;
	error: string;
}

export function useUpdateWorkspaceFeatures(
	workspaceSlug: string,
	messages: UpdateWorkspaceFeaturesMessages,
) {
	const queryClient = useQueryClient();
	const workspaceQueryKey = workspaceDetailsOptions(workspaceSlug).queryKey;
	const workspacesQueryKey = workspaceListOptions().queryKey;
	const mutationKey = ["workspace", workspaceSlug, "features"] as const;

	return useMutation({
		...updateFeaturesMutation(),
		mutationKey,
		scope: { id: `workspace:${workspaceSlug}:features` },
		onMutate: async () => {
			await Promise.all([
				queryClient.cancelQueries({ queryKey: workspaceQueryKey }),
				queryClient.cancelQueries({ queryKey: workspacesQueryKey }),
			]);
		},
		onError: (error) => {
			toast.error(messages.error, {
				description: error instanceof Error ? error.message : undefined,
			});
		},
		onSuccess: (updated, variables) => {
			const workspacePatch = selectWorkspaceFeatures(updated, variables.body);
			queryClient.setQueryData<Workspace>(workspaceQueryKey, (workspace) =>
				workspace ? { ...workspace, ...workspacePatch } : workspace,
			);
			const listPatch = selectWorkspaceListFeatures(updated, variables.body);
			queryClient.setQueryData<WorkspaceListItem[]>(workspacesQueryKey, (workspaces) =>
				workspaces?.map((workspace) =>
					workspace.workspaceSlug === workspaceSlug ? { ...workspace, ...listPatch } : workspace,
				),
			);
			toast.success(messages.success);
		},
		onSettled: () => {
			if (queryClient.isMutating({ mutationKey }) === 1) {
				void queryClient.invalidateQueries({ queryKey: workspaceQueryKey });
				void queryClient.invalidateQueries({ queryKey: workspacesQueryKey });
			}
		},
	});
}

function selectWorkspaceFeatures(
	source: Workspace,
	request: UpdateWorkspaceFeaturesRequest,
): UpdateWorkspaceFeaturesRequest {
	return {
		...("practiceReviewEventEnabled" in request
			? { practiceReviewEventEnabled: source.practiceReviewEventEnabled }
			: {}),
		...("practiceReviewRequestEnabled" in request
			? { practiceReviewRequestEnabled: source.practiceReviewRequestEnabled }
			: {}),
		...("practicesEnabled" in request ? { practicesEnabled: source.practicesEnabled } : {}),
		...("boardReviewsEnabled" in request
			? { boardReviewsEnabled: source.boardReviewsEnabled }
			: {}),
	};
}

function selectWorkspaceListFeatures(
	source: Workspace,
	request: UpdateWorkspaceFeaturesRequest,
): Partial<WorkspaceListItem> {
	return "practicesEnabled" in request ? { practicesEnabled: source.practicesEnabled } : {};
}
