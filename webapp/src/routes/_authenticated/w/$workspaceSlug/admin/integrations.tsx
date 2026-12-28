import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Outlet } from "@tanstack/react-router";

import { getIntegrationCatalogOptions, getWorkspaceOptions } from "@/api/@tanstack/react-query.gen";
import { syncPollInterval } from "@/areas/connections/admin/integrations/sync-format";
import { WorkspaceSyncFreshnessBanner } from "@/areas/connections/admin/integrations/WorkspaceSyncFreshnessBanner";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { workspaceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations")({
	head: workspaceAdminHead(PAGE_LABELS.integrations),
	component: IntegrationsSection,
});

/** The sidebar and the pages show these two reads, so the section reads them again on each of its pages. */
function IntegrationsSection() {
	const path = Route.useParams();
	const refetchInterval = syncPollInterval(false);
	useQuery({ ...getIntegrationCatalogOptions({ path }), refetchInterval });
	useQuery({ ...getWorkspaceOptions({ path }), refetchInterval });
	return (
		<div className="space-y-6">
			<WorkspaceSyncFreshnessBanner />
			<Outlet />
		</div>
	);
}
