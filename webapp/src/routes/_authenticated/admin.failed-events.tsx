import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { FailedEvents } from "@/areas/connections/admin/integrations/FailedEvents";
import { useInstallationFailedEvents } from "@/areas/connections/hooks/use-failed-events";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { DocLink } from "@/components/patterns/details/DocLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { instanceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/admin/failed-events")({
	head: instanceAdminHead(PAGE_LABELS["instance-failed-events"]),
	component: AdminFailedEventsPage,
});

function AdminFailedEventsPage() {
	const { failedEvents, challenge, closeChallenge } = useInstallationFailedEvents();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["instance-failed-events"]}
				description={
					<>
						These GitHub App installation events have no workspace. For events in a workspace, open
						its Integrations page.{" "}
						<DocLink doc="failedEventReplay">Replay a failed webhook event</DocLink>.
					</>
				}
			/>

			<FailedEvents {...failedEvents} showErrorClass />

			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						closeChallenge();
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...confirmAccess}
			/>
		</PageLayout>
	);
}
