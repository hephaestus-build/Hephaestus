import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Outlet } from "@tanstack/react-router";
import { connectionCatalog } from "@/areas/context/connections/hooks/connection-cache";
import { syncPollInterval } from "@/areas/context/connections/lib/sync-poll";

import { WorkspaceSyncFreshnessBanner } from "@/areas/context/connections/admin/integrations/WorkspaceSyncFreshnessBanner";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { workspaceDetailsOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations")({
	head: workspaceAdminHead(PAGE_LABELS.integrations),
	component: IntegrationsSection,
});

/** The sidebar and the pages show these two reads, so the section reads them again on each of its pages. */
function IntegrationsSection() {
	const path = Route.useParams();
	const refetchInterval = syncPollInterval(false);
	useQuery({ ...connectionCatalog(path.workspaceSlug), refetchInterval });
	useQuery({ ...workspaceDetailsOptions(path.workspaceSlug), refetchInterval });
	return (
		<div className="space-y-6">
			<WorkspaceSyncFreshnessBanner />
			<Outlet />
		</div>
	);
}
