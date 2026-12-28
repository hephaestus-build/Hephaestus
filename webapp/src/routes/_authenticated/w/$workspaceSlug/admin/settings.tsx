import { createFileRoute } from "@tanstack/react-router";

import { workspaceAdminAccess } from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";

import { redirectWorkspaceAdminLink } from "@/routes/_authenticated/w/$workspaceSlug/-redirect-workspace-admin-link";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/settings")({
	staticData: { redirectOnly: true, workspaceAccess: { ...workspaceAdminAccess, suspended: true } },
	beforeLoad: ({ params, location }) =>
		redirectWorkspaceAdminLink(
			params.workspaceSlug,
			location.hash === "connection-notices" ? "integrations" : "settings",
			location,
		),
});
