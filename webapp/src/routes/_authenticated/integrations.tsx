import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";

import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { IntegrationCallbackPage } from "@/areas/context/connections/admin/integrations/IntegrationCallbackPage";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

import { connectResultSearch } from "./w/$workspaceSlug/admin/integrations/-integrations-search";

export const Route = createFileRoute("/_authenticated/integrations")({
	head: pageHead("Connecting an integration"),
	component: IntegrationsCallback,
	// The server's redirect. `reason` is a code, and the page has the text for it.
	validateSearch: z.object({
		status: connectResultSearch.status,
		connectionId: z.int().positive().optional().catch(undefined),
		reason: connectResultSearch.reason,
		kind: z.enum(["GITHUB", "SLACK", "FIGMA"]).optional().catch(undefined),
		workspaceSlug: z
			.string()
			.regex(/^(?!.*--)[a-z0-9][a-z0-9-]{1,49}[a-z0-9]$/u)
			.optional()
			.catch(undefined),
	}),
	beforeLoad: ({ search }) => {
		if (typeof window === "undefined") {
			return;
		}
		const { kind, workspaceSlug, connectionId } = search;
		if (kind === undefined || workspaceSlug === undefined) {
			return;
		}
		let detail: string[] | undefined;
		if (search.status === "error") {
			detail = [`add:${kind}`];
		} else if (search.status === "success" && connectionId !== undefined) {
			detail = [`connection:${connectionId}`];
		}
		throw redirect({
			to: "/w/$workspaceSlug/admin/integrations",
			params: { workspaceSlug },
			search:
				detail === undefined
					? {}
					: { status: search.status, reason: search.reason, tool: kind, detail },
		});
	},
});

function IntegrationsCallback() {
	const { status, reason } = Route.useSearch();
	// The provider sent no workspace back, so the link opens the one the app chrome shows.
	const { chromeWorkspaceSlug } = useActiveWorkspaceSlug();

	return (
		<IntegrationCallbackPage status={status} reason={reason} workspaceSlug={chromeWorkspaceSlug} />
	);
}
