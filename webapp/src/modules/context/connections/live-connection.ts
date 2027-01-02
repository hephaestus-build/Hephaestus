import type { IntegrationCatalogEntry, ConnectionSyncStatus } from "@/api/types.gen";
import { refKey } from "@/domain/items/item-reference";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";

/**
 * The connection whose sync a page shows. The entry also names a disconnected one, which has none. One that is still in
 * setup counts.
 */
export function liveConnectionId(entry: IntegrationCatalogEntry | undefined) {
	return entry?.connectionState === "DISCONNECTED" ? undefined : entry?.connectionId;
}

/** An old bookmark without a selection works only when it names exactly one catalog row. */
export function selectedConnection(
	catalog: readonly IntegrationCatalogEntry[] | undefined,
	connectionId: number | undefined,
	accepts: (entry: IntegrationCatalogEntry) => boolean,
) {
	const matches = catalog?.filter(
		(entry) =>
			(connectionId === undefined || entry.connectionId === connectionId) && accepts(entry),
	);
	return matches?.length === 1 ? matches[0] : undefined;
}

/** A problem or the pause of an admin stops the sync, and the server offers no action on the connection. */
export function syncStopped(entry: Pick<IntegrationCatalogEntry, "noActionReason"> | undefined) {
	return entry?.noActionReason === "PROBLEM" || entry?.noActionReason === "PAUSED";
}

export type SyncConnection = Pick<
	IntegrationCatalogEntry,
	"connectionId" | "kind" | "reference" | "connectionState" | "scope"
>;

/** A cached reading may still describe a previous connection at the same address. */
export function syncStatusOf(
	entry: SyncConnection | undefined,
	reading: ConnectionSyncStatus | undefined,
) {
	if (
		!entry ||
		!reading ||
		entry.connectionId !== reading.connectionId ||
		entry.kind !== reading.kind
	) {
		return;
	}
	const left = entry.reference;
	const right = reading.reference;
	if (!isVisibleReference(left) || !isVisibleReference(right)) {
		return;
	}
	return refKey(left) === refKey(right) ? reading : undefined;
}
