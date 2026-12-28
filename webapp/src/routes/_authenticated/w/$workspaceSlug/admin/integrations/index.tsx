import { createFileRoute } from "@tanstack/react-router";

import { redirectWorkspaceAdminLink } from "@/routes/_authenticated/w/$workspaceSlug/-redirect-workspace-admin-link";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/")({
	beforeLoad: ({ params, location }) =>
		redirectWorkspaceAdminLink(params.workspaceSlug, "integrations", location),
});
