import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { toast } from "@/lib/toast";

import { listWorkspacesQueryKey } from "@/api/@tanstack/react-query.gen";
import { purgeWorkspace } from "@/api/sdk.gen";
import type { ListWorkspacesResponse } from "@/api/types.gen";
import type { WorkspaceDangerZoneSettingsProps } from "@/areas/workspaces/admin/settings/WorkspaceDangerZoneSettings";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import {
	isProblemType,
	problemDetailOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

/** The reader's ownership of the workspace and its deletion, for the danger zone of its settings. */
export function useWorkspaceDangerZone(
	workspaceSlug: string,
): Omit<WorkspaceDangerZoneSettingsProps, "workspaceSlug"> {
	const queryClient = useQueryClient();
	const navigate = useNavigate();
	const role = useQuery({
		...workspaceMembershipQueryOptions(workspaceSlug),
		enabled: hasText(workspaceSlug),
	});
	// Deleting a workspace cannot be undone, so the server asks for a recent sign-in instead of deleting.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const leave = () => {
		void navigate({ to: "/", replace: true });
		void queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
	};
	// The workspace stays in the list until the server has finished.
	const deletionGoesOn = (title: string) => {
		toast.info(title, {
			description: "It finishes by itself. You do not have to delete the workspace again.",
			duration: Number.POSITIVE_INFINITY,
		});
		leave();
	};
	const purge = useMutation({
		// The status tells a finished deletion from one that goes on, and the generated mutation drops it.
		mutationFn: async () => purgeWorkspace({ path: { workspaceSlug }, throwOnError: true }),
		onSuccess: ({ response }) => {
			if (response.status === 202) {
				deletionGoesOn("Hephaestus is still deleting the workspace");
				return;
			}
			toast.success("Workspace deleted");
			queryClient.setQueryData(listWorkspacesQueryKey(), (workspaces?: ListWorkspacesResponse) =>
				workspaces?.filter((workspace) => workspace.workspaceSlug !== workspaceSlug),
			);
			leave();
		},
		onError: (e) => {
			const stepUp = stepUpChallengeOf(e);
			if (stepUp !== undefined) {
				setChallenge(stepUp);
				return;
			}
			// The recovery record is still being saved. The answer does not say whether the deletion has ended.
			if (isProblemType(e, "journal-pending")) {
				deletionGoesOn("Hephaestus accepted the deletion");
				return;
			}
			toast.error("We could not delete the workspace", { description: problemDetailOf(e) });
		},
	});

	let ownerCheck: WorkspaceDangerZoneSettingsProps["ownerCheck"] = { status: "pending" };
	if (role.data != null) {
		ownerCheck = { status: "known", owner: hasMinimumWorkspaceRole(role.data.role, "OWNER") };
	} else if (role.isError) {
		ownerCheck = {
			status: "failed",
			retrying: role.isFetching,
			onRetry: () => {
				void role.refetch();
			},
		};
	}
	return {
		ownerCheck,
		deleting: purge.isPending,
		onDelete: async () => {
			await purge.mutateAsync();
		},
		confirmation: {
			open: challenge !== undefined,
			onOpenChange: (open) => {
				if (!open) {
					setChallenge(undefined);
				}
			},
			maxAgeSeconds: challenge?.maxAgeSeconds,
			providers: confirmAccess.providers,
			loading: confirmAccess.loading,
			error: confirmAccess.error,
			onRetry: confirmAccess.retry,
			retrying: confirmAccess.retrying,
			onSignIn: confirmAccess.signIn,
		},
	};
}
