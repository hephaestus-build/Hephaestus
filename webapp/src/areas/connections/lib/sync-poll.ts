/**
 * How often the Integrations pages read again: every 5 seconds what a running sync changes, and
 * every 60 seconds anything else, so that a sync or a change that somebody else started shows up.
 * When a sync ends, `useConnectionSyncStatus` reads all of it again at once.
 */
export function syncPollInterval(isSyncing: boolean): number {
	return isSyncing ? 5000 : 60_000;
}
