import { TriangleAlertIcon } from "lucide-react";

import { DocLink } from "@/components/patterns/details/DocLink";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import type { DocKey } from "@/lib/doc-targets";

export interface WorkspaceIntegrationNotEnabledProps {
	/** The integration's name as the catalog gives it, such as "Outline". */
	displayName: string;
	/** The operator guide that says how to enable it. */
	doc: DocKey;
}

/**
 * Stands in for the actions of an integration that this instance has not enabled: the server cannot
 * connect it, and it refuses each action on a connection from before, so a control here could only fail.
 */
export function WorkspaceIntegrationNotEnabled({
	displayName,
	doc,
}: WorkspaceIntegrationNotEnabledProps) {
	return (
		<Alert variant="warning">
			<TriangleAlertIcon />
			<AlertTitle>{displayName} is not enabled on this instance</AlertTitle>
			<AlertDescription>
				You cannot connect or use it until an instance operator{" "}
				<DocLink doc={doc}>enables the {displayName} integration</DocLink>.
			</AlertDescription>
		</Alert>
	);
}
