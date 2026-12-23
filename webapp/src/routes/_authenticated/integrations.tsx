import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";

import { ConnectOutcomeCard } from "@/areas/connections/admin/integrations/ConnectOutcomeCard";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pageHead } from "@/lib/page-title";

import { connectResultSearch } from "./w/$workspaceSlug/admin/integrations/-connect-result-search";

export const Route = createFileRoute("/_authenticated/integrations")({
	head: pageHead("Connecting an integration"),
	component: IntegrationsCallback,
	// The server's redirect. `reason` is a code, and the page has the text for it.
	validateSearch: z.object({
		...connectResultSearch,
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
		const slug = search.workspaceSlug;
		if (slug === undefined) {
			return;
		}
		throw redirect({
			to: "/w/$workspaceSlug/admin/integrations/slack",
			params: { workspaceSlug: slug },
			search: { status: search.status, reason: search.reason },
		});
	},
});

function IntegrationsCallback() {
	const { status, reason } = Route.useSearch();
	// The provider sent no workspace back, so the link opens the one the app chrome shows.
	const { chromeWorkspaceSlug } = useActiveWorkspaceSlug();

	return (
		<div className="mx-auto w-full max-w-md">
			<ConnectOutcomeCard status={status} reason={reason} workspaceSlug={chromeWorkspaceSlug} />
		</div>
	);
}
