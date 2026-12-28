import { createFileRoute, redirect } from "@tanstack/react-router";

import { overviewSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-search";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/overview",
)({
	validateSearch: overviewSearchSchema,
	beforeLoad: ({ params, search }) => {
		throw redirect({
			to: "/w/$workspaceSlug/reviews",
			params,
			search: { ...search, order: undefined },
			replace: true,
		});
	},
});
