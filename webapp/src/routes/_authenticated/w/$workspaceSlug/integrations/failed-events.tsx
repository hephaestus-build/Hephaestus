import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";

import { FailedEvents } from "@/areas/connections/admin/integrations/FailedEvents";
import { useWorkspaceFailedEvents } from "@/areas/connections/hooks/use-failed-events";
import { PageBack, workspaceIntegrationsBackParent } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { workspaceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/integrations/failed-events")(
	{
		staticData: { workspaceAccess: workspaceAdminAccess },
		beforeLoad: requireWorkspaceAdmin,
		head: workspaceAdminHead(PAGE_LABELS["failed-events"]),
		// The events replayed on this page belong to one workspace.
		remountDeps: ({ params }) => params.workspaceSlug,
		component: WorkspaceFailedEventsPage,
	},
);

function WorkspaceFailedEventsPage() {
	const { workspaceSlug } = Route.useParams();
	return (
		<PageLayout>
			<PageHeader
				back={<PageBack parent={workspaceIntegrationsBackParent(workspaceSlug)} />}
				title={PAGE_LABELS["failed-events"]}
				description={
					<>
						The workspace may be missing changes from these events. A sync brings back most changes.
						To recover a deletion or a message to Hephaestus, replay the event. Give your instance
						operator the event number and time to check the server log.
					</>
				}
			/>
			<FailedEvents {...useWorkspaceFailedEvents(workspaceSlug)} />
		</PageLayout>
	);
}
