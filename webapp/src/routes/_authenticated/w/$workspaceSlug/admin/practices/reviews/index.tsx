import { createFileRoute, redirect } from "@tanstack/react-router";

import { reviewsSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-search";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/reviews/")({
	validateSearch: reviewsSearchSchema,
	beforeLoad: ({ params, search }) => {
		// A shared link can open several records over a filtered list. Keep the whole stack.
		throw redirect({
			to: "/w/$workspaceSlug/reviews",
			params,
			search: { ...search, range: search.range === "30d" ? undefined : search.range },
			replace: true,
		});
	},
});
