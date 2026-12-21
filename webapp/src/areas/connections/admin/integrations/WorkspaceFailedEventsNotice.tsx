import { Link } from "@tanstack/react-router";
import { TriangleAlertIcon } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

export interface WorkspaceFailedEventsNoticeProps {
	workspaceSlug: string;
}

/** Leads from the integrations overview to the failed events, which no connection card shows. */
export function WorkspaceFailedEventsNotice({ workspaceSlug }: WorkspaceFailedEventsNoticeProps) {
	return (
		<Alert variant="warning">
			<TriangleAlertIcon />
			<AlertTitle>Hephaestus could not handle some events</AlertTitle>
			<AlertDescription>
				What they reported can be missing here. Sync now brings back most changes to your work. It
				does not answer a message to Hephaestus, or remove a message that someone deleted in Slack.
				For those, replay the event.{" "}
				<Link to="/w/$workspaceSlug/admin/integrations/failed-events" params={{ workspaceSlug }}>
					Review failed events
				</Link>
			</AlertDescription>
		</Alert>
	);
}
