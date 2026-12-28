import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring-plans")({
	beforeLoad: ({ params }) => {
		throw redirect({ to: "/w/$workspaceSlug/plans", params, replace: true });
	},
});
