import { createFileRoute, notFound, redirect } from "@tanstack/react-router";

/** Emails sent before the connections had one list link to these pages (compatibility policy § Posted links). */
const MOVED = new Set(["scm", "slack", "outline"]);

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/$page")({
	beforeLoad: ({ params: { workspaceSlug, page } }) => {
		if (!MOVED.has(page)) {
			throw notFound();
		}
		throw redirect({
			to: "/w/$workspaceSlug/admin/integrations",
			params: { workspaceSlug },
			replace: true,
		});
	},
});
