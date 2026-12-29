import { Link } from "@tanstack/react-router";
import { TriangleAlertIcon } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

export interface WorkspaceFailedEventsNoticeProps {
	workspaceSlug: string;
}

/** Leads from an integrations warning to the list where an admin can replay failed events. */
export function WorkspaceFailedEventsNotice({ workspaceSlug }: WorkspaceFailedEventsNoticeProps) {
	return (
		<Alert variant="warning">
			<TriangleAlertIcon />
			<AlertTitle>Some events failed</AlertTitle>
			<AlertDescription>
				<Link to="/w/$workspaceSlug/integrations/failed-events" params={{ workspaceSlug }}>
					Review failed events
				</Link>
			</AlertDescription>
		</Alert>
	);
}
