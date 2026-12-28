import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";

const searchSchema = z.object({
	after: z.string().max(128).optional().catch(undefined),
	review: z.string().max(56).optional().catch(undefined),
});

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/my-reviews")({
	validateSearch: searchSchema,
	beforeLoad: ({ params, search }) => {
		const reviewId = z.guid().safeParse(search.review?.split("/")[0]);
		if (reviewId.success) {
			throw redirect({
				to: "/w/$workspaceSlug/reviews/$reviewId",
				params: { ...params, reviewId: reviewId.data },
				replace: true,
			});
		}
		throw redirect({
			to: "/w/$workspaceSlug/work/reviews",
			params,
			search: { after: search.after },
			replace: true,
		});
	},
});
