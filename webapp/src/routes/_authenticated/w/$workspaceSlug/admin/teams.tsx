import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/teams")({
	beforeLoad: ({ params }) => {
		throw redirect({ to: "/w/$workspaceSlug/people", params, hash: "teams", replace: true });
	},
});
