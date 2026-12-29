import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/")({
	beforeLoad: ({ params }) => {
		throw redirect({ to: "/w/$workspaceSlug/practices", params, search: { view: "workspace" } });
	},
});
