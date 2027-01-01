import type { QueryClient } from "@tanstack/react-query";

import { getIntegrationCatalogOptions } from "@/api/@tanstack/react-query.gen";
import { scmSettings } from "@/areas/context/connections/lib/settings";

/**
 * Emails sent before the connections had one list link to these pages (compatibility policy §
 * Posted links). Each named the connections of one kind of tool.
 */
const FORMER_PAGES: Record<string, (kind: string) => boolean> = {
	scm: (kind) => scmSettings(kind) !== undefined,
	slack: (kind) => kind === "SLACK",
	outline: (kind) => kind === "OUTLINE",
};

export const isFormerPage = (page: string) => Object.hasOwn(FORMER_PAGES, page);

/** The old page showed one connection. Where the workspace has exactly one, the link opens it. */
export async function onlyConnectionOf(
	queryClient: QueryClient,
	workspaceSlug: string,
	page: string,
): Promise<number | undefined> {
	const ofPage = FORMER_PAGES[page];
	if (!ofPage) {
		return undefined;
	}
	const catalog = await queryClient
		.query({
			...getIntegrationCatalogOptions({ path: { workspaceSlug } }),
			staleTime: "static",
			retry: false,
		})
		.catch(() => []);
	const connections = catalog.filter(
		({ kind, connectionId }) => connectionId !== undefined && ofPage(kind),
	);
	return connections.length === 1 ? connections[0]?.connectionId : undefined;
}
