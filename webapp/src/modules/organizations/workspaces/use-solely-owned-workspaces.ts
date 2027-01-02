import { useQuery } from "@tanstack/react-query";

import { panelState } from "@/lib/panel-state";
import { workspaceListOptions } from "@/modules/organizations/workspaces/workspace-cache";

/** The workspaces that lose their last owner when the signed-in account goes. */
export function useSolelyOwnedWorkspaces() {
	return panelState(useQuery(workspaceListOptions()), (listed) => ({
		status: "ready" as const,
		items: listed
			.filter((workspace) => workspace.onlyOwner)
			.map((workspace) => ({
				slug: workspace.workspaceSlug,
				name: workspace.displayName,
				membersOpen: workspace.status === "ACTIVE",
			})),
	}));
}
