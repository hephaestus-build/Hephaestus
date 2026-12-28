import { createFileRoute } from "@tanstack/react-router";
import { redirectWorkspaceAdminLink } from "@/routes/_authenticated/w/$workspaceSlug/-redirect-workspace-admin-link";

import { workspaceAdminHead } from "@/lib/page-title";

import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";
import { scmSearch, workspaceScmKind } from "./-scm-route-data";
import { ScmIntegrationPage } from "./-ScmIntegrationPage";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/integrations/github")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: async (options) => {
		await requireWorkspaceAdmin(options);
		const { params, location } = options;
		const kind = await workspaceScmKind(options);
		if (kind === "GITLAB") {
			redirectWorkspaceAdminLink(params.workspaceSlug, "integrations/gitlab", location);
		}
	},
	validateSearch: scmSearch,
	head: workspaceAdminHead("GitHub"),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: SourceControlIntegration,
});

function SourceControlIntegration() {
	return <ScmIntegrationPage {...Route.useParams()} search={Route.useSearch()} provider="GITHUB" />;
}
