import { createFileRoute, Outlet } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { WorkspaceSyncFreshnessBanner } from "@/areas/connections/admin/integrations/WorkspaceSyncFreshnessBanner";
import { useSyncEvents } from "@/areas/connections/hooks/use-sync-events";
import { SyncLivenessProvider } from "@/areas/connections/hooks/use-sync-liveness";
import { workspaceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations")({
	head: workspaceAdminHead(PAGE_LABELS.integrations),
	component: IntegrationsLayout,
});

function IntegrationsLayout() {
	const { workspaceSlug } = Route.useParams();
	const livePushUnavailable = useSyncEvents(workspaceSlug);

	return (
		<SyncLivenessProvider livePushUnavailable={livePushUnavailable}>
			<div className="space-y-6">
				<WorkspaceSyncFreshnessBanner />
				<Outlet />
			</div>
		</SyncLivenessProvider>
	);
}
