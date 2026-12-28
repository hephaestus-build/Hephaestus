import { createFileRoute } from "@tanstack/react-router";
import { redirectWorkspaceAdminLink } from "@/routes/_authenticated/w/$workspaceSlug/-redirect-workspace-admin-link";

import { workspaceAdminHead } from "@/lib/page-title";

import { requireWorkspaceAdmin } from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";
import { ScmIntegrationPage, scmSearch } from "./-ScmIntegrationPage";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/integrations/github")({
	beforeLoad: async (options) => {
		await requireWorkspaceAdmin(options);
		const { context, params, location } = options;
		const kind = context.workspace?.providerType ?? context.administrationWorkspace?.kind;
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
