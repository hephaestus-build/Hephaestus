import { createFileRoute } from "@tanstack/react-router";

import { redirectWorkspaceAdminLink } from "@/routes/_authenticated/w/$workspaceSlug/-redirect-workspace-admin-link";
import { workspaceScmKind } from "@/routes/_authenticated/w/$workspaceSlug/integrations/-scm-route-data";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/scm")({
	staticData: { redirectOnly: true },
	beforeLoad: async (options) => {
		const { params, location } = options;
		const kind = await workspaceScmKind(options);
		const service = kind === "GITLAB" ? "gitlab" : "github";
		redirectWorkspaceAdminLink(params.workspaceSlug, `integrations/${service}`, location);
	},
});
