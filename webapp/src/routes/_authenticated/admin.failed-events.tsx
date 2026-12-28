import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/failed-events")({
	beforeLoad: ({ search }) => {
		throw redirect({
			to: "/admin/workspaces/access",
			search,
			hash: "failed-events",
			replace: true,
		});
	},
});
