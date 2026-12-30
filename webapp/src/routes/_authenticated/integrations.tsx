import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";

import { IntegrationCallbackPage } from "@/areas/connections/admin/integrations/IntegrationCallbackPage";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pageHead } from "@/lib/page-title";

import { connectResultSearch } from "./w/$workspaceSlug/admin/integrations/-integrations-search";

export const Route = createFileRoute("/_authenticated/integrations")({
	head: pageHead("Connecting an integration"),
	component: IntegrationsCallback,
	// The server's redirect. `reason` is a code, and the page has the text for it.
	validateSearch: z.object({
		status: connectResultSearch.status,
		reason: connectResultSearch.reason,
		kind: z.enum(["GITHUB", "SLACK"]).optional().catch(undefined),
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
		const { kind, workspaceSlug } = search;
		if (kind === undefined || workspaceSlug === undefined) {
			return;
		}
		throw redirect({
			to: "/w/$workspaceSlug/admin/integrations",
			params: { workspaceSlug },
			// A failed attempt opens the form again, so the next step is in view.
			search: {
				status: search.status,
				reason: search.reason,
				tool: kind,
				detail: search.status === "error" ? [`add:${kind}`] : undefined,
			},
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
