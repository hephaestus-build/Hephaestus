import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { z } from "zod";

import { listMyReviewsOptions } from "@/api/@tanstack/react-query.gen";
import type { CursorPageDtoMyReview } from "@/api/types.gen";
import { reviewRefetchInterval } from "@/areas/reviews/hooks/review-refetch-interval";
import { MyReviewsPage } from "@/areas/reviews/my-reviews/MyReviewsPage";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { pageHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { useSearchPatch } from "@/lib/search-params";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const searchSchema = z.object({ after: z.string().max(128).optional().catch(undefined) });
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/work_/reviews")({
	validateSearch: searchSchema,
	head: pageHead("Reviews of your work"),
	staticData: { workspaceAccess: { role: "MEMBER", instanceAdmin: false } },
	component: WorkReviews,
});

function WorkReviews() {
	const { workspaceSlug } = Route.useParams();
	const { after } = Route.useSearch();
	const patch = useSearchPatch<z.infer<typeof searchSchema>>();
	const options = listMyReviewsOptions({
		path: { workspaceSlug },
		query: { cursor: after, size: 20 },
	});
	const query = useQuery({
		...options,
		gcTime: 0,
		refetchInterval: reviewRefetchInterval(({ content }: CursorPageDtoMyReview) =>
			content.some(({ status }) => isActiveReview(status)),
		),
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return (
		<MyReviewsPage
			reviews={panelState(query, (data) => ({ status: "ready" as const, data }))}
			earlierPage={after !== undefined}
			onPage={(next) => patch({ after: next })}
			reviewLink={(row) => (
				<Link
					to="/w/$workspaceSlug/reviews/$reviewId"
					params={{ workspaceSlug, reviewId: row.reviewId }}
					search={{ mine: true }}
				/>
			)}
		/>
	);
}
