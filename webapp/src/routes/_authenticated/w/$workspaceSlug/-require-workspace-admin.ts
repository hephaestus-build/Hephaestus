import type { QueryClient } from "@tanstack/react-query";
import { redirect } from "@tanstack/react-router";

import type { Workspace } from "@/api/types.gen";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import type { WorkspaceRouteAccess } from "@/lib/workspace-route-access";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";

export const workspaceAdminAccess = {
	role: "ADMIN",
	instanceAdmin: true,
} satisfies WorkspaceRouteAccess;

export async function requireWorkspaceAdmin({
	context,
	params,
}: {
	context: { queryClient: QueryClient; administrationWorkspace?: Workspace };
	params: { workspaceSlug: string };
}) {
	if (context.administrationWorkspace !== undefined) {
		return;
	}
	const membership = await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
	if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
		throw redirect({ to: "/w/$workspaceSlug", params, replace: true });
	}
}
