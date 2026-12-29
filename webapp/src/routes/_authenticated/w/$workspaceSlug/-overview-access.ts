import type { QueryClient } from "@tanstack/react-query";
import { redirect } from "@tanstack/react-router";

import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";

/** The Overview and its Activity page are outside the `admin/` layout, so each checks the role itself. */
export async function requireOverviewAccess({
	context,
	params,
}: {
	context: { queryClient: QueryClient; administrationWorkspace?: unknown };
	params: { workspaceSlug: string };
}) {
	if (context.administrationWorkspace !== undefined) {
		return { overviewMember: false };
	}
	const membership = await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
	if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
		throw redirect({ to: "/w/$workspaceSlug", params, replace: true });
	}
	return { overviewMember: true };
}
