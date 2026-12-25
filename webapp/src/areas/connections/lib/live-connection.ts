import type { IntegrationCatalogEntry } from "@/api/types.gen";

/**
 * The connection whose sync a page shows. The entry also names a disconnected one, which has none. One that is still in
 * setup counts.
 */
export function liveConnectionId(entry: IntegrationCatalogEntry | undefined) {
	return entry?.connectionState === "DISCONNECTED" ? undefined : entry?.connectionId;
}
