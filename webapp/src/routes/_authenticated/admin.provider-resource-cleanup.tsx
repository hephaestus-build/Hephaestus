import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/provider-resource-cleanup")({
	beforeLoad: ({ search }) =>
		redirect({
			to: "/admin/workspaces/access",
			search,
			replace: true,
			hash: "provider-resource-cleanup",
		}),
});
