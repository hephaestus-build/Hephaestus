import { createFileRoute, redirect } from "@tanstack/react-router";

import { feedbackSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-search";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/feedback",
)({
	validateSearch: feedbackSearchSchema,
	beforeLoad: ({ params, search }) => {
		const failed =
			search.partlyDelivered === true ||
			search.state?.some((value) => value === "FAILED" || value === "UNCONFIRMED") === true;
		throw redirect({
			to: "/w/$workspaceSlug/mentoring",
			params,
			search: { ...search, failed: failed || undefined },
			hash: "feedback-history",
			replace: true,
		});
	},
});
