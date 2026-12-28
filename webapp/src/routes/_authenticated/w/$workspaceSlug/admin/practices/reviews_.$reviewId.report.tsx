import { createFileRoute, redirect } from "@tanstack/react-router";

import { reportSearchSchema } from "@/areas/reviews/admin/practice-reviews/report/report-search";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews_/$reviewId/report",
)({
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	validateSearch: reportSearchSchema,
	beforeLoad: ({ params, search }) => {
		throw redirect({
			to: "/w/$workspaceSlug/reviews/$reviewId",
			params,
			search,
			hash: "repository-report",
			replace: true,
		});
	},
});
