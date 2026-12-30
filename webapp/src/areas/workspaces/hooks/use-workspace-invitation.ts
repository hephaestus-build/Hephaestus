import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	getWorkspaceJoinLinkOptions,
	replaceWorkspaceJoinLinkMutation,
	revokeWorkspaceJoinLinkMutation,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceInvitationState } from "@/areas/workspaces/admin/members/WorkspaceInvitation";
import { copyToClipboard } from "@/lib/clipboard";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

/** The invitation link of a workspace. Undefined when the workspace has none to offer. */
export function useWorkspaceInvitation(
	workspaceSlug: string,
	enabled = true,
): WorkspaceInvitationState | undefined {
	const queryClient = useQueryClient();
	const path = { workspaceSlug };
	const linkOptions = getWorkspaceJoinLinkOptions({ path });
	const invitation = useQuery({ ...linkOptions, enabled, gcTime: 0, staleTime: 0 });
	const refreshLink = async () => queryClient.resetQueries({ queryKey: linkOptions.queryKey });
	const replaceLink = useMutation({
		...replaceWorkspaceJoinLinkMutation(),
		gcTime: 0,
		onSettled: refreshLink,
		onError: (error) =>
			toast.error("We could not confirm the new invitation.", {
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
	if (!enabled || invitation.data?.available === false) {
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
		pending: replaceLink.isPending || revokeLink.isPending || invitation.isFetching,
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
