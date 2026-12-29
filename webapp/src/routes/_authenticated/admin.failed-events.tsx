import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/failed-events")({
	beforeLoad: ({ search }) =>
		redirect({ to: "/admin/workspaces/access", search, replace: true, hash: "failed-events" }),
});
