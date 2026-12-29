import { redirect } from "@tanstack/react-router";

import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";
import type { Route as WorkspaceRoute } from "./route";

export async function requireReviewAdmin(
	context: Pick<typeof WorkspaceRoute.types.allContext, "queryClient" | "administrationWorkspace">,
	workspaceSlug: string,
) {
	if (context.administrationWorkspace !== undefined) {
		return;
	}
	const membership = await resolveWorkspaceMembership(context.queryClient, workspaceSlug);
	if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
		throw redirect({
			to: "/w/$workspaceSlug/work/reviews",
			params: { workspaceSlug },
			replace: true,
		});
	}
}
