import { createFileRoute, redirect } from "@tanstack/react-router";

import { resultsSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-search";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/results",
)({
	validateSearch: resultsSearchSchema,
	beforeLoad: ({ params, search }) => {
		const { severity, outcome, order, markedIncorrect, accepted, ...scope } = search;
		const mark = markedIncorrect === true ? "INCORRECT" : "ACCEPTED";
		throw redirect({
			to: "/w/$workspaceSlug/reviews",
			params,
			search: {
				...scope,
				severity: severity?.[0],
				outcome: outcome?.[0],
				mark: markedIncorrect === true || accepted === true ? mark : undefined,
				mostActionable: order === "ACTIONABILITY" ? true : undefined,
				order: order === "OLDEST" ? order : undefined,
			},
			replace: true,
		});
	},
});
