import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/learning/")({
	beforeLoad: ({ params }) => {
		throw redirect({ to: "/w/$workspaceSlug/learning/outcomes", params, replace: true });
	},
});
