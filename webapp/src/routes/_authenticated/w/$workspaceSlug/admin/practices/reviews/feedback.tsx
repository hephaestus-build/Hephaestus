import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/feedback",
)({
	beforeLoad: ({ params, location }) => {
		const state = location.search.state;
		const failed =
			Array.isArray(state) && state.some((value) => value === "FAILED" || value === "UNCONFIRMED");
		throw redirect({
			to: "/w/$workspaceSlug/mentoring",
			params,
			search: { failed: failed || undefined },
			replace: true,
		});
	},
});
