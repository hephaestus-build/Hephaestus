import { useQuery } from "@tanstack/react-query";

import {
	getIntegrationCatalogOptions,
	getWorkspaceSetupOptions,
	listConnectionsOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	setupSources,
	sourceSetupRows,
	type SyncFact,
	syncFact,
} from "@/domain/integrations/source-setup";
import { confirmedData } from "@/lib/panel-state";

/** While a first sync is waiting or running, the summary reads the connections again this often. */
export const SETUP_SYNC_POLL_MS = 15_000;

function inFlight(fact: SyncFact): boolean {
	return fact.status === "waiting" || fact.status === "syncing";
}

/** The setup rows of the tools that a workspace connects, with the reads that they come from. */
export function useSourceSetup(workspaceSlug: string, { enabled }: { enabled: boolean }) {
	const path = { workspaceSlug };
	const catalogQuery = useQuery({ ...getIntegrationCatalogOptions({ path }), enabled });
	// These reads poll while a first sync is waiting or running, and stop once the facts settle.
	const setupQuery = useQuery({
		...getWorkspaceSetupOptions({ path }),
		enabled,
		refetchInterval: (query) =>
			query.state.data?.sources?.some(
				(source) => source.usable && source.selected && !source.ready && !source.failed,
			) === true
				? SETUP_SYNC_POLL_MS
				: false,
	});
	const connectionsQuery = useQuery({
		...listConnectionsOptions({ path }),
		enabled,
		refetchInterval: (query) =>
			query.state.data?.some(
				({ progress }) => progress !== undefined && inFlight(syncFact(progress)),
			) === true
				? SETUP_SYNC_POLL_MS
				: false,
	});
	return {
		rows: sourceSetupRows(
			setupSources(
				confirmedData(setupQuery)?.sources,
				confirmedData(catalogQuery),
				confirmedData(connectionsQuery),
			),
		),
		reads: [catalogQuery, setupQuery, connectionsQuery],
	};
}
