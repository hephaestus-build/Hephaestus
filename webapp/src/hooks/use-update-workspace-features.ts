import { useMutation, useQueryClient } from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import type {
	UpdateWorkspaceFeaturesRequest,
	Workspace,
	WorkspaceListItem,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import {
	getWorkspaceQueryKey,
	listWorkspacesQueryKey,
	updateFeaturesMutation,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";

export interface UpdateWorkspaceFeaturesMessages {
	success: string;
	error: string;
}

export function useUpdateWorkspaceFeatures(
	workspaceSlug: string,
	messages: UpdateWorkspaceFeaturesMessages,
) {
	const queryClient = useQueryClient();
	const workspaceQueryKey = getWorkspaceQueryKey({ path: { workspaceSlug } });
	const workspacesQueryKey = listWorkspacesQueryKey();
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
		...("teamMentorEnabled" in request ? { teamMentorEnabled: source.teamMentorEnabled } : {}),
	};
}

function selectWorkspaceListFeatures(
	source: Workspace,
	request: UpdateWorkspaceFeaturesRequest,
): Partial<WorkspaceListItem> {
	return "practicesEnabled" in request ? { practicesEnabled: source.practicesEnabled } : {};
}
