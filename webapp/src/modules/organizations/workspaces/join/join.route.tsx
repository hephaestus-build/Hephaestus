import { createFileRoute, redirect } from "@tanstack/react-router";

import { storeJoinToken } from "@/modules/organizations/workspaces/join/join-token";

/**
 * A workspace join link opens `/join/<workspaceSlug>#<token>`. Before any gate runs, this entry moves the token
 * out of the URL and replaces the history entry with the join page. Sign-in, consent, a passkey step and an expired
 * session then copy an address that holds no secret.
 */
export const Route = createFileRoute("/join/$workspaceSlug")({
	beforeLoad: ({ params, location, preload }) => {
		throw redirect({
			to: "/join/$workspaceSlug/confirm",
			params,
			// A preload leaves for nowhere, so it stores nothing.
			search: {
				arrival: preload ? undefined : storeJoinToken(params.workspaceSlug, location.hash),
			},
			replace: true,
		});
	},
});
