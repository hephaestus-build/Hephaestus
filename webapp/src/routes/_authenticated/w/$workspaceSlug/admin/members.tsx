import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/members")({
	beforeLoad: ({ params, search }) => {
		throw redirect({ to: "/w/$workspaceSlug/people", params, search, replace: true });
	},
});
