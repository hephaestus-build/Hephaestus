import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { PageBack, workspaceIntegrationsBackParent } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { useWorkspaceFailedEvents } from "@/modules/context/sync/use-failed-events";
import { WorkspaceFailedEvents } from "@/modules/context/sync/WorkspaceFailedEvents";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/integrations/failed-events",
)({
	head: workspaceAdminHead(PAGE_LABELS["failed-events"]),
	// The events replayed on this page belong to one workspace.
	remountDeps: ({ params }) => params.workspaceSlug,
	component: WorkspaceFailedEventsPage,
});

function WorkspaceFailedEventsPage() {
	const { workspaceSlug } = Route.useParams();
	return (
		<PageLayout>
			<PageHeader
				back={<PageBack parent={workspaceIntegrationsBackParent(workspaceSlug)} />}
				title={PAGE_LABELS["failed-events"]}
				description="The workspace may be missing changes from these events. Give the event number and time to your instance operator so they can check the server log."
			/>
			<WorkspaceFailedEvents {...useWorkspaceFailedEvents(workspaceSlug)} />
		</PageLayout>
	);
}
