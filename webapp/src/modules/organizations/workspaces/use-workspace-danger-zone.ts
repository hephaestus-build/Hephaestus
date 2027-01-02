import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { toast } from "@/lib/toast";

import { purgeWorkspace } from "@/api/sdk.gen";
import type { ListWorkspacesResponse } from "@/api/types.gen";
import {
	isProblemType,
	problemDetailOf,
	type StepUpChallenge,
	stepUpChallengeOf,
	type StepUpRequest,
} from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { hasMinimumWorkspaceRole } from "@/modules/organizations/workspaces/shared/workspace-roles";
import {
	ownMembershipOptions,
	workspaceListOptions,
} from "@/modules/organizations/workspaces/workspace-cache";
import type { WorkspaceDangerZoneSettingsProps } from "@/modules/organizations/workspaces/WorkspaceDangerZoneSettings";

/** The reader's ownership of the workspace and its deletion, for the danger zone of its settings. */
export function useWorkspaceDangerZone(
	workspaceSlug: string,
): Omit<WorkspaceDangerZoneSettingsProps, "workspaceSlug"> & { signInRequest: StepUpRequest } {
	const queryClient = useQueryClient();
	const navigate = useNavigate();
	const role = useQuery({
		...ownMembershipOptions(workspaceSlug),
		enabled: hasText(workspaceSlug),
	});
	// Deleting a workspace cannot be undone, so the server asks for a recent sign-in instead of deleting.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const leave = () => {
		void navigate({ to: "/", replace: true });
		void queryClient.invalidateQueries({ queryKey: workspaceListOptions().queryKey });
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
			queryClient.setQueryData(
				workspaceListOptions().queryKey,
				(workspaces?: ListWorkspacesResponse) =>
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
		signInAsked: challenge !== undefined,
		signInRequest: { challenge, onClose: () => setChallenge(undefined) },
	};
}
