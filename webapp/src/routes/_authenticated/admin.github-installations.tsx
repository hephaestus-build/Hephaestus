import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/github-installations")({
	beforeLoad: ({ search }) =>
		redirect({
			to: "/admin/workspaces/access",
			search,
			replace: true,
			hash: "github-installations",
		}),
});
