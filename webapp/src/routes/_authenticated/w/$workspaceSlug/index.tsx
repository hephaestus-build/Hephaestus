import { createFileRoute, redirect } from "@tanstack/react-router";

/**
 * The address of a workspace opens the reader's practices where the workspace reviews them, and their
 * work everywhere else, including when the gate could not read the workspace list. The search travels
 * along, since the app chrome reads its own parameters from the page that opens.
 */
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/")({
	beforeLoad: ({ context, params, location }) => {
		throw redirect({
			to:
				context.workspace?.practicesEnabled === true
					? "/w/$workspaceSlug/practices"
					: "/w/$workspaceSlug/work",
			params,
			search: { ...location.search, view: "yours" },
			replace: true,
		});
	},
});
