import { EraserIcon } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

/**
 * Stands in for the connect action while the erasure of an ended connection is not finished: until then the server
 * refuses a new connection. It promises no time, because the server knows none.
 */
export function WorkspaceIntegrationErasing({
	titleId,
}: {
	/** For a page on which the control that ended the connection hands its focus to this title. */
	titleId?: string;
}) {
	return (
		<Alert>
			<EraserIcon />
			<AlertTitle id={titleId} tabIndex={titleId === undefined ? undefined : -1}>
				Hephaestus is still erasing the data
			</AlertTitle>
			<AlertDescription>
				It tries again every few minutes. This page updates when the data is erased.
			</AlertDescription>
		</Alert>
	);
}
