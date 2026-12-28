import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/releases")({
	beforeLoad: ({ params }) => {
		throw redirect({
			to: "/w/$workspaceSlug/practices",
			params,
			search: { view: "workspace", practiceDecision: true },
			replace: true,
		});
	},
});
