import { createFileRoute, redirect } from "@tanstack/react-router";

/** Administration has no page of its own: its address opens the workspace overview. */
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/")({
	beforeLoad: ({ params, search }) => {
		throw redirect({ to: "/w/$workspaceSlug/overview", params, search, replace: true });
	},
});
