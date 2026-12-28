import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/provider-resource-cleanup")({
	beforeLoad: ({ search }) => {
		throw redirect({
			to: "/admin/workspaces/access",
			search,
			hash: "provider-resource-cleanup",
			replace: true,
		});
	},
});
