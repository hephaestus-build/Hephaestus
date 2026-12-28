import { createFileRoute, redirect } from "@tanstack/react-router";

import { problemsSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-search";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/problems",
)({
	validateSearch: problemsSearchSchema,
	beforeLoad: ({ params, search }) => {
		const { severity, markedIncorrect, accepted, ...scope } = search;
		const mark = markedIncorrect === true ? "INCORRECT" : "ACCEPTED";
		throw redirect({
			to: "/w/$workspaceSlug/reviews",
			params,
			search: {
				...scope,
				severity: severity?.[0],
				hasProblem: true,
				mark: markedIncorrect === true || accepted === true ? mark : undefined,
			},
			replace: true,
		});
	},
});
