import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/feedback",
)({
	validateSearch: z.object({
		state: z
			.union([z.string(), z.array(z.string())])
			.optional()
			.catch(undefined),
		partlyDelivered: z.literal(true).optional().catch(undefined),
	}),
	beforeLoad: ({ params, search: { state, partlyDelivered } }) => {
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
