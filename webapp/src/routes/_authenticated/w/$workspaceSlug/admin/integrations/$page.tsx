import { createFileRoute, notFound, redirect } from "@tanstack/react-router";

import { getIntegrationCatalogOptions } from "@/api/@tanstack/react-query.gen";
import { scmSettings } from "@/areas/connections/lib/settings";

/**
 * Emails sent before the connections had one list link to these pages (compatibility policy §
 * Posted links). Each named the connections of one kind of tool.
 */
const MOVED: Record<string, (kind: string) => boolean> = {
	scm: (kind) => scmSettings(kind) !== undefined,
	slack: (kind) => kind === "SLACK",
	outline: (kind) => kind === "OUTLINE",
};

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/$page")({
	beforeLoad: async ({ context, params: { workspaceSlug, page } }) => {
		const moved = Object.hasOwn(MOVED, page) ? MOVED[page] : undefined;
		if (!moved) {
			throw notFound();
		}
		// The old page showed one connection. Where the workspace has exactly one, the link opens it.
		const catalog = await context.queryClient
			.query({
				...getIntegrationCatalogOptions({ path: { workspaceSlug } }),
				staleTime: "static",
				retry: false,
			})
			.catch(() => []);
		const connections = catalog.filter(
			({ kind, connectionId }) => connectionId !== undefined && moved(kind),
		);
		const only = connections.length === 1 ? connections[0]?.connectionId : undefined;
		throw redirect({
			to: "/w/$workspaceSlug/admin/integrations",
			params: { workspaceSlug },
			search: only === undefined ? {} : { detail: [`connection:${only}`] },
			replace: true,
		});
	},
});
