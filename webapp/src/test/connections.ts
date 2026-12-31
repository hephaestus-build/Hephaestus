import type { ConnectionDetail, IntegrationCatalogEntry } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

/**
 * The row of `/connections` for a catalog entry that names a connection. The server sends the same
 * state, problem and next step in both reads, so a test writes them once.
 */
export function connectionsOf(
	catalog: readonly Wire<IntegrationCatalogEntry>[],
	progress?: Wire<ConnectionDetail>["progress"],
): Wire<ConnectionDetail>[] {
	return catalog.flatMap((entry) =>
		entry.connectionId === undefined
			? []
			: [
					{
						id: entry.connectionId,
						kind: entry.kind,
						family: "SCM",
						reference: entry.reference,
						displayName: entry.displayName,
						state: entry.connectionState ?? "ACTIVE",
						etag: entry.connectionEtag ?? '"1"',
						nextAction: entry.nextAction,
						noActionReason: entry.noActionReason,
						problem: entry.problem,
						eraseAfter: entry.eraseAfter,
						disconnectEffects: entry.disconnectEffects,
						managedAtProvider: entry.managedAtProvider,
						credentialsStored: entry.credentialsStored,
						createdAt: "2026-01-01T00:00:00Z",
						updatedAt: "2026-01-01T00:00:00Z",
						progress,
					},
				],
	);
}
