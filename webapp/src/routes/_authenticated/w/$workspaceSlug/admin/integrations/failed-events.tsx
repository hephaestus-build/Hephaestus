import { createFileRoute } from "@tanstack/react-router";

import { redirectWorkspaceAdminLink } from "@/routes/_authenticated/w/$workspaceSlug/-redirect-workspace-admin-link";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/integrations/failed-events",
)({
	staticData: { redirectOnly: true },
	beforeLoad: ({ params, location }) =>
		redirectWorkspaceAdminLink(params.workspaceSlug, "integrations/failed-events", location),
});
