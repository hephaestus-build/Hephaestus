import { redirect } from "@tanstack/react-router";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";

export async function requirePracticeAdmin({
	context,
	params,
}: {
	context: {
		administrationWorkspace?: unknown;
		queryClient: Parameters<typeof resolveWorkspaceMembership>[0];
	};
	params: { workspaceSlug: string };
}) {
	if (context.administrationWorkspace === undefined) {
		const membership = await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
		if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
			throw redirect({
				to: "/w/$workspaceSlug/practices",
				params,
				search: { view: "workspace" },
				replace: true,
			});
		}
	}
}
