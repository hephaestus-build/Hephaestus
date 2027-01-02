import type { UseQueryResult } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { z } from "zod";

import type { FollowedItemTrace } from "@/api/types.gen";
import { useWorkspaceFeatures } from "@/app/access/use-workspace-features";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { InlineLink } from "@/components/ui/inline-link";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { panelState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useSearchPatch } from "@/lib/search-params";
import { useOwnItemTrace } from "@/modules/evaluation/traces/use-own-item-trace";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { MyReviewsPage } from "@/modules/reviews/history/MyReviewsPage";
import { useMyReviews, useMyReviewsOnSettle } from "@/modules/reviews/history/use-my-reviews";
import { reviewRefetchInterval } from "@/modules/reviews/review/shared/review-refetch-interval";

const searchSchema = z.object({
	after: z.string().max(128).optional().catch(undefined),
	review: z
		.string()
		.regex(/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\/[1-9]\d{0,18}$/iu)
		.optional()
		.catch(undefined),
});
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/my-reviews")({
	head: pageHead(PAGE_LABELS["my-reviews"]),
	validateSearch: searchSchema,
	remountDeps: ({ params }) => params.workspaceSlug,
	component: MyReviewsRoute,
});

function refused<T>(query: UseQueryResult<T, unknown>) {
	return query.isError && !problemIsRetryable(query.error);
}
function lastRead<T>(query: UseQueryResult<T, unknown>) {
	if (query.data !== undefined && !refused(query)) {
		return { status: "ready" as const, data: query.data };
	}
	return panelState(query, (data) => ({ status: "ready" as const, data }));
}

/** A reader who can no longer open the work sees only the state of their own request. */
function statusOf({ live, review }: FollowedItemTrace) {
	return live?.status ?? review.status;
}

function MyReviewsRoute() {
	const { workspaceSlug } = Route.useParams();
	const { after, review } = Route.useSearch();
	const patch = useSearchPatch<z.infer<typeof searchSchema>>();
	const { practicesEnabled } = useWorkspaceFeatures(workspaceSlug);
	const list = useMyReviews(workspaceSlug, after);
	const [reviewId, itemId] = review?.split("/") ?? [];
	const detail = useOwnItemTrace(
		workspaceSlug,
		{ itemId, reviewId },
		{
			enabled: review !== undefined && !refused(list),
			refetchInterval: reviewRefetchInterval((trace: FollowedItemTrace) =>
				isActiveReview(statusOf(trace)),
			),
		},
	);
	const active = detail.data !== undefined && isActiveReview(statusOf(detail.data));
	useMyReviewsOnSettle(workspaceSlug, after, reviewId, active);
	const trace = detail.data;
	return (
		// Work links here from its head, so this page has its own title and none of the tabs of Work.
		<PageSectionContext value={undefined}>
			<MyReviewsPage
				back={
					<PageBackLink render={<Link to="/w/$workspaceSlug/work" params={{ workspaceSlug }} />}>
						Back to Work
					</PageBackLink>
				}
				reviews={lastRead(list)}
				earlierPage={after !== undefined}
				stale={
					(detail.isError && detail.data !== undefined && !refused(detail)) ||
					(list.isError && list.data !== undefined && !refused(list))
				}
				selected={review}
				onSelect={(key) => patch({ review: key })}
				onPage={(next) => patch({ after: next, review: undefined })}
				detail={lastRead(detail)}
				runs={trace?.runs.map((run, index) => (
					<InlineLink
						key={run.run}
						tone="action"
						render={
							<Link
								to="/w/$workspaceSlug/my-reviews/$review/runs/$run"
								params={{ workspaceSlug, review: trace.review.id, run: run.run }}
							/>
						}
					>
						{trace.runs.length === 1 ? "See how the review ran" : `See how run ${index + 1} went`}
					</InlineLink>
				))}
				reviewLink={
					reviewId !== undefined && practicesEnabled === true ? (
						<InlineLink
							tone="action"
							render={<ReviewLink workspaceSlug={workspaceSlug} reviewId={reviewId} />}
						>
							Open review
						</InlineLink>
					) : undefined
				}
			/>
		</PageSectionContext>
	);
}
