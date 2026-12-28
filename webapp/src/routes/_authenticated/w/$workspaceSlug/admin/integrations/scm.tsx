import { createFileRoute } from "@tanstack/react-router";

import { redirectWorkspaceAdminLink } from "@/routes/_authenticated/w/$workspaceSlug/-redirect-workspace-admin-link";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/scm")({
	beforeLoad: ({ params, location, context }) => {
		const kind = context.workspace?.providerType ?? context.administrationWorkspace?.kind;
		const service = kind === "GITLAB" ? "gitlab" : "github";
		redirectWorkspaceAdminLink(params.workspaceSlug, `integrations/${service}`, location);
	},
});
