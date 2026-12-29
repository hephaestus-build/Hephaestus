import { createFileRoute, redirect } from "@tanstack/react-router";

import { reviewSearchSchema } from "@/areas/practices/admin/practices/review/review-sections";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/review")({
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	validateSearch: reviewSearchSchema,
	beforeLoad: ({ params, search, location }) => {
		throw redirect({
			to: "/w/$workspaceSlug/reviews/settings",
			params,
			search,
			hash: location.hash,
			replace: true,
		});
	},
});
