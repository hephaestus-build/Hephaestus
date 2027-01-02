import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	replaceWorkspaceJoinLinkMutation,
	revokeWorkspaceJoinLinkMutation,
} from "@/api/@tanstack/react-query.gen";
import { copyToClipboard } from "@/lib/clipboard";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import type { WorkspaceInvitationState } from "@/modules/organizations/workspaces/join/WorkspaceInvitation";
import { joinLinkOptions } from "@/modules/organizations/workspaces/workspace-cache";

/** The invitation link of a workspace. Undefined while it is not enabled. */
export function useWorkspaceInvitation(
	workspaceSlug: string,
	enabled = true,
): WorkspaceInvitationState | undefined {
	const queryClient = useQueryClient();
	const path = { workspaceSlug };
	const linkOptions = joinLinkOptions(workspaceSlug);
	const invitation = useQuery({ ...linkOptions, enabled, gcTime: 0, staleTime: 0 });
	// The mutation stays pending until this read ends, so nobody copies the old link meanwhile.
	const refreshLink = async () => queryClient.invalidateQueries({ queryKey: linkOptions.queryKey });
	const replaceLink = useMutation({
		...replaceWorkspaceJoinLinkMutation(),
		gcTime: 0,
		onSettled: refreshLink,
		onError: (error) =>
			toast.error("Couldn’t confirm the new invitation.", {
				description: problemDetailOf(error),
			}),
	});
	const revokeLink = useMutation({
		...revokeWorkspaceJoinLinkMutation(),
		onSettled: refreshLink,
		onError: (error) => {
			if (problemStatusOf(error) !== 404) {
				toast.error("We could not confirm that the link was revoked.", {
					description: problemDetailOf(error),
				});
			}
		},
	});
	if (!enabled) {
		return undefined;
	}
	if (invitation.isError) {
		return {
			status: "error",
			retry: () => {
				void invitation.refetch();
			},
		};
	}
	if (invitation.isPending) {
		return { status: "loading" };
	}
	const { token } = invitation.data;
	return {
		status: "ready",
		pending: pendingChange({
			replace: replaceLink.isPending,
			revoke: revokeLink.isPending,
			read: invitation.isFetching,
		}),
		copy:
			token === undefined
				? undefined
				: () =>
						copyToClipboard(
							`${window.location.origin}/join/${encodeURIComponent(workspaceSlug)}#${token}`,
							"Invitation link copied",
						),
		replace: () => replaceLink.mutate({ path }),
		revoke: () => revokeLink.mutate({ path }),
	};
}

function pendingChange({ replace, revoke, read }: Record<"replace" | "revoke" | "read", boolean>) {
	if (replace) {
		return "replace";
	}
	if (revoke) {
		return "revoke";
	}
	return read ? "read" : undefined;
}
