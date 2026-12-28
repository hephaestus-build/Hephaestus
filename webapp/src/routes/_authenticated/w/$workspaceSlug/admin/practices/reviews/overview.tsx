import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/overview",
)({
	beforeLoad: ({ params, search }) => {
		throw redirect({ to: "/w/$workspaceSlug/overview", params, search, replace: true });
	},
});
