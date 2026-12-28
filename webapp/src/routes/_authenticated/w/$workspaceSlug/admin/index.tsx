import { createFileRoute } from "@tanstack/react-router";

import { redirectWorkspaceAdminLink } from "@/routes/_authenticated/w/$workspaceSlug/-redirect-workspace-admin-link";

/** Administration has no page of its own: its address opens the workspace overview. */
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/")({
	staticData: { redirectOnly: true },
	beforeLoad: ({ params, location }) =>
		redirectWorkspaceAdminLink(params.workspaceSlug, "overview", location),
});
