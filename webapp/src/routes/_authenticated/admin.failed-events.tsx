import { createFileRoute } from "@tanstack/react-router";
import { InboxIcon } from "lucide-react";

import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import { FailedEvents } from "@/areas/connections/admin/integrations/FailedEvents";
import { useInstallationFailedEvents } from "@/areas/connections/hooks/use-failed-events";
import { DocLink } from "@/components/common/DocLink";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { instanceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/admin/failed-events")({
	head: instanceAdminHead("Failed events"),
	component: AdminFailedEventsPage,
});

function AdminFailedEventsPage() {
	const { failedEvents, challenge, closeChallenge } = useInstallationFailedEvents();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	return (
		<PageLayout>
			<PageHeader
				icon={<InboxIcon />}
				title="Failed events"
				description={
					<>
						GitHub App installation events that Hephaestus could not handle and that belong to no
						workspace. Each workspace lists its own failed events under Integrations. To find the
						cause first, read{" "}
						<DocLink doc="failedEventReplay">Replay a failed webhook event</DocLink>.
					</>
				}
			/>

			<FailedEvents {...failedEvents} />

			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						closeChallenge();
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				providers={confirmAccess.providers}
				loading={confirmAccess.loading}
				error={confirmAccess.error}
				onRetry={confirmAccess.retry}
				retrying={confirmAccess.retrying}
				onSignIn={confirmAccess.signIn}
			/>
		</PageLayout>
	);
}
