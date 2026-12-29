import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";

import { IntegrationCallbackPage } from "@/areas/connections/admin/integrations/IntegrationCallbackPage";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pageHead } from "@/lib/page-title";

import { connectResultSearch } from "./w/$workspaceSlug/admin/integrations/-connect-result-search";

export const Route = createFileRoute("/_authenticated/integrations")({
	head: pageHead("Connecting an integration"),
	component: IntegrationsCallback,
	// The server's redirect. `reason` is a code, and the page has the text for it.
	validateSearch: z.object({
		...connectResultSearch,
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
			to: DETAIL_ROUTE[kind],
			params: { workspaceSlug },
			search: { status: search.status, reason: search.reason },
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
