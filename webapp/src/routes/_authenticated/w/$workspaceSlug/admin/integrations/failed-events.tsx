import { createFileRoute } from "@tanstack/react-router";
import { InboxIcon } from "lucide-react";

import { FailedEvents } from "@/areas/connections/admin/integrations/FailedEvents";
import { useWorkspaceFailedEvents } from "@/areas/connections/hooks/use-failed-events";
import { PageBack } from "@/components/layout/PageBack";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { workspaceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/integrations/failed-events",
)({
	head: workspaceAdminHead("Failed events"),
	// The events replayed on this page belong to one workspace.
	remountDeps: ({ params }) => params.workspaceSlug,
	component: WorkspaceFailedEventsPage,
});

function WorkspaceFailedEventsPage() {
	const { workspaceSlug } = Route.useParams();
	return (
		<PageLayout>
			<PageHeader
				back={
					<PageBack
						parent={{
							path: `/w/${encodeURIComponent(workspaceSlug)}/admin/integrations`,
							name: "Integrations",
						}}
					/>
				}
				icon={<InboxIcon />}
				title="Failed events"
				description="Events from your connected tools that Hephaestus could not handle. What they reported can be missing in this workspace. Your instance operator can look for the cause in the server log with the event number and the time."
			/>
			<FailedEvents {...useWorkspaceFailedEvents(workspaceSlug)} />
		</PageLayout>
	);
}
