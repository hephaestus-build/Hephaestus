import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/mentoring-plans/$planId",
)({
	beforeLoad: ({ params }) => {
		throw redirect({ to: "/w/$workspaceSlug/plans/$planId", params, replace: true });
	},
});
