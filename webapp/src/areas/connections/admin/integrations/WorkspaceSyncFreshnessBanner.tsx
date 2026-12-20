import { onlineManager } from "@tanstack/react-query";
import { RssIcon, WifiOffIcon } from "lucide-react";
import { useSyncExternalStore } from "react";

import { useLivePushUnavailable } from "@/areas/connections/hooks/use-sync-liveness";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";

function useIsOnline(): boolean {
	return useSyncExternalStore(
		(onStoreChange) => onlineManager.subscribe(onStoreChange),
		() => onlineManager.isOnline(),
		() => true,
	);
}

/**
 * The region stays mounted, so the change that brings a message is announced. A region that mounts
 * with its text inside is not (ARIA22).
 */
export function WorkspaceSyncFreshnessBanner() {
	const isOnline = useIsOnline();
	const livePushUnavailable = useLivePushUnavailable();

	return (
		<AlertRegion className="mx-auto max-w-5xl">
			{!isOnline && (
				<Alert variant="warning">
					<WifiOffIcon />
					<AlertTitle>You’re offline</AlertTitle>
					<AlertDescription>
						Everything below is a snapshot. Sync status stopped updating when the connection
						dropped. It will catch up once you’re back online.
					</AlertDescription>
				</Alert>
			)}
			{isOnline && livePushUnavailable && (
				<Alert>
					<RssIcon />
					<AlertTitle>Live updates are unavailable</AlertTitle>
					<AlertDescription>This section refreshes on a timer instead.</AlertDescription>
				</Alert>
			)}
		</AlertRegion>
	);
}
