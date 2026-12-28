import { createFileRoute, Outlet, redirect } from "@tanstack/react-router";

import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring")({
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	beforeLoad: async ({ context, params }) => {
		const membership =
			context.administrationWorkspace === undefined
				? await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug)
				: undefined;
		if (
			context.administrationWorkspace === undefined &&
			!hasMinimumWorkspaceRole(membership?.role, "ADMIN")
		) {
			throw redirect({ to: "/w/$workspaceSlug", params, replace: true });
		}
	},
	component: () => <Outlet />,
});
