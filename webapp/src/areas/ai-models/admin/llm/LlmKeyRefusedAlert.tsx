import { KeyRoundIcon } from "lucide-react";

import type { LlmConnection } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

export interface LlmKeyRefusedAlertProps {
	connection: Pick<LlmConnection, "displayName" | "hasApiKey" | "keyRefusedAt">;
}

/**
 * Says in either console that the provider refuses the API key of a connection, and since when. It
 * draws nothing while the provider accepts the key.
 */
export function LlmKeyRefusedAlert({
	connection: { displayName, hasApiKey, keyRefusedAt },
}: LlmKeyRefusedAlertProps) {
	if (!keyRefusedAt) {
		return null;
	}
	return (
		<Alert variant="warning">
			<KeyRoundIcon />
			<AlertTitle>
				{hasApiKey
					? `The provider refuses the API key of “${displayName}”`
					: `The provider of “${displayName}” asks for an API key`}
			</AlertTitle>
			<AlertDescription>
				{hasApiKey
					? "Its models cannot answer. Edit the connection and enter a new API key."
					: "Its models cannot answer. Edit the connection and enter an API key."}{" "}
				First refused <RelativeTime value={keyRefusedAt} />.
			</AlertDescription>
		</Alert>
	);
}
