import type { IntegrationCatalogEntry } from "@/api/types.gen";

/**
 * The connection that a disconnect erases, and the entity tag of the state that the admin saw. A dialog keeps the target
 * that it opened with: the page behind it refreshes, and another admin can connect the integration again meanwhile.
 */
export interface DisconnectTarget {
	reference: IntegrationCatalogEntry["reference"];
	connectionId: number;
	etag: string;
}

/** Undefined until the server names both, so no page offers a disconnect that the server must refuse. */
export function disconnectTargetOf({
	connectionId,
	connectionEtag,
	reference,
}: IntegrationCatalogEntry): DisconnectTarget | undefined {
	return connectionId === undefined || connectionEtag === undefined
		? undefined
		: { connectionId, reference, etag: connectionEtag };
}
