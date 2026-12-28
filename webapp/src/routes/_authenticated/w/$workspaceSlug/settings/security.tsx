import { createFileRoute } from "@tanstack/react-router";

import { WorkspaceMcpClientGrantsSection } from "@/areas/workspaces/admin/settings/WorkspaceMcpClientGrantsSection";
import { WorkspacePasskeyPolicySection } from "@/areas/workspaces/admin/settings/WorkspacePasskeyPolicySection";
import { useWorkspaceMcpClientGrants } from "@/areas/workspaces/hooks/use-workspace-mcp-client-grants";
import { useWorkspacePasskeySettings } from "@/areas/workspaces/hooks/use-workspace-passkey-settings";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { workspaceAdminHead } from "@/lib/page-title";

import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/settings/security")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: requireWorkspaceAdmin,
	head: workspaceAdminHead(PAGE_LABELS["workspace-security"]),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: WorkspaceSecurity,
});

function WorkspaceSecurity() {
	const path = Route.useParams();
	const { administrationWorkspaceSlug } = useWorkspaceAccess();
	const passkeys = useWorkspacePasskeySettings({
		...path,
		outsideMembership: administrationWorkspaceSlug === path.workspaceSlug,
	});
	const clients = useWorkspaceMcpClientGrants(path);
	return (
		<PageLayout>
			<PageHeader title="Workspace settings" />
			<div className="max-w-3xl space-y-8">
				<WorkspacePasskeyPolicySection {...passkeys} />
				{clients && (
					<WorkspaceMcpClientGrantsSection
						{...clients}
						address={
							new URL(
								`/api/workspaces/${encodeURIComponent(path.workspaceSlug)}/mcp`,
								window.location.origin,
							).href
						}
					/>
				)}
			</div>
		</PageLayout>
	);
}
