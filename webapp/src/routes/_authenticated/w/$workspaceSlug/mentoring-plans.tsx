import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring-plans")({
	beforeLoad: () => {
		throw redirect({ to: "/home/plans", replace: true });
	},
});
