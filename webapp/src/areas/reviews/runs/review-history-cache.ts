import { listReviewsOptions } from "@/api/@tanstack/react-query.gen";

export const finishedItemReviews = (workspaceSlug: string) =>
	listReviewsOptions({
		path: { workspaceSlug },
		query: { size: 1, kind: "ITEM", status: ["COMPLETE", "PARTIAL"] },
	});
