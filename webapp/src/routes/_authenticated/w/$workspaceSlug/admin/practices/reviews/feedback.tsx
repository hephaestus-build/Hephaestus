import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/feedback",
)({
	beforeLoad: ({ params, location }) => {
		const { state, partlyDelivered } = location.search;
		const states = Array.isArray(state) ? state : [state];
		const failed =
			partlyDelivered === true ||
			states.some((value) => value === "FAILED" || value === "UNCONFIRMED");
		throw redirect({
			to: "/w/$workspaceSlug/mentoring",
			params,
			search: { failed: failed || undefined },
			replace: true,
		});
	},
});
