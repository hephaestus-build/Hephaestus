import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/github-installations")({
	beforeLoad: ({ search }) => {
		throw redirect({
			to: "/admin/workspaces/access",
			search,
			hash: "github-installations",
			replace: true,
		});
	},
});
