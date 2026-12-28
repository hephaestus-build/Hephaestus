import { createFileRoute } from "@tanstack/react-router";
import { redirectWorkspaceAdminLink } from "@/routes/_authenticated/w/$workspaceSlug/-redirect-workspace-admin-link";

import { workspaceAdminHead } from "@/lib/page-title";

import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";
import { scmSearch, workspaceScmKind } from "./-scm-route-data";
import { ScmIntegrationPage } from "./-ScmIntegrationPage";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/integrations/gitlab")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: async (options) => {
		await requireWorkspaceAdmin(options);
		const { params, location } = options;
		const kind = await workspaceScmKind(options);
		if (kind === "GITHUB") {
			redirectWorkspaceAdminLink(params.workspaceSlug, "integrations/github", location);
		}
	},
	validateSearch: scmSearch,
	head: workspaceAdminHead("GitLab"),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: SourceControlIntegration,
});

function SourceControlIntegration() {
	return <ScmIntegrationPage {...Route.useParams()} search={Route.useSearch()} provider="GITLAB" />;
}
