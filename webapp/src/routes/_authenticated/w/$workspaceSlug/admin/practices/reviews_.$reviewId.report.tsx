import { createFileRoute, redirect } from "@tanstack/react-router";

import { reportSearchSchema } from "@/areas/reviews/admin/practice-reviews/report/report-search";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews_/$reviewId/report",
)({
	validateSearch: reportSearchSchema,
	beforeLoad: ({ params, search, location }) => {
		throw redirect({
			to: "/w/$workspaceSlug/reviews/$reviewId/report",
			params,
			search,
			hash: location.hash,
			replace: true,
		});
	},
});
