import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { panelState } from "@/lib/panel-state";

import { leaveWorkspaceMutation } from "@/api/@tanstack/react-query.gen";
import type { ListWorkspacesResponse } from "@/api/types.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import type { LeaveWorkspaceSectionProps } from "@/modules/organizations/workspaces/LeaveWorkspaceSection";
import {
	ownMembershipOptions,
	workspaceListOptions,
} from "@/modules/organizations/workspaces/workspace-cache";

/** The reader's workspaces and leaving one, for the Workspaces section of the settings. */
export function useLeaveWorkspace({
	onLeft,
}: {
	onLeft: (workspaceSlug: string) => void;
}): LeaveWorkspaceSectionProps {
	const queryClient = useQueryClient();
	const workspaces = useQuery(workspaceListOptions());
	const leave = useMutation({
		...leaveWorkspaceMutation(),
		onSuccess: (_data, { path: { workspaceSlug } }) => {
			const name =
				workspaces.data?.find((workspace) => workspace.workspaceSlug === workspaceSlug)
					?.displayName ?? workspaceSlug;
			toast.success(`You left ${name}`);
			onLeft(workspaceSlug);
			queryClient.setQueryData(workspaceListOptions().queryKey, (listed?: ListWorkspacesResponse) =>
				listed?.filter((workspace) => workspace.workspaceSlug !== workspaceSlug),
			);
			queryClient.removeQueries({
				queryKey: ownMembershipOptions(workspaceSlug).queryKey,
			});
			void queryClient.invalidateQueries({ queryKey: workspaceListOptions().queryKey });
		},
	});
	return {
		state: panelState(workspaces, (rows) => ({
			status: "ready" as const,
			workspaces: rows.map(({ workspaceSlug, displayName }) => ({
				slug: workspaceSlug,
				name: displayName,
			})),
		})),
		leavingSlug: leave.isPending ? leave.variables.path.workspaceSlug : undefined,
		leaveError: leave.error == null ? undefined : problemDetailOf(leave.error),
		onLeave: async (workspaceSlug) => {
			await leave.mutateAsync({ path: { workspaceSlug } });
		},
		onDismissError: () => leave.reset(),
	};
}
