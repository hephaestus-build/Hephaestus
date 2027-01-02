import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/learning/")({
	beforeLoad: ({ params }) => {
		throw redirect({ to: "/w/$workspaceSlug/admin/learning/outcomes", params, replace: true });
	},
});
