import { createFileRoute, redirect } from "@tanstack/react-router";

import { levelRecord } from "@/areas/reviews/admin/practice-reviews/review-layers";
import { parsePracticeReviewLevels } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { reviewsSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-search";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/reviews/")({
	validateSearch: reviewsSearchSchema,
	beforeLoad: ({ params, search }) => {
		const front = parsePracticeReviewLevels(search.detail).at(-1);
		const record = front === undefined ? undefined : levelRecord(front);
		const itemId = record?.kind === "item" ? record.id : search.itemId;
		if (itemId !== undefined) {
			throw redirect({
				to: "/w/$workspaceSlug/work/$itemId",
				params: { ...params, itemId },
				replace: true,
			});
		}
		if (record?.kind === "review") {
			throw redirect({
				to: "/w/$workspaceSlug/reviews/$reviewId",
				params: { ...params, reviewId: record.id },
				replace: true,
			});
		}
		throw redirect({ to: "/w/$workspaceSlug/reviews", params, search, replace: true });
	},
});
