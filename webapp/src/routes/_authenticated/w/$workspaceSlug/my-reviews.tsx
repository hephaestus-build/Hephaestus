import { useQuery, type UseQueryResult } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { z } from "zod";

import {
	getOwnItemEvaluationTraceOptions,
	listMyReviewsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { CursorPageDtoMyReview, FollowedItemTrace } from "@/api/types.gen";
import { useWorkspaceFeatures } from "@/app/access/use-workspace-features";
import { reviewRefetchInterval } from "@/areas/reviews/hooks/review-refetch-interval";
import { MyReviewsPage } from "@/areas/reviews/runs/mine/MyReviewsPage";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { InlineLink } from "@/components/ui/inline-link";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { useInvalidateOnSettle } from "@/lib/hooks/use-invalidate-on-settle";
import { panelState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useSearchPatch } from "@/lib/search-params";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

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

function MyReviewsRoute() {
	const { workspaceSlug } = Route.useParams();
	const { after, review } = Route.useSearch();
	const patch = useSearchPatch<z.infer<typeof searchSchema>>();
	const { practicesEnabled } = useWorkspaceFeatures(workspaceSlug);
	const listOptions = listMyReviewsOptions({
		path: { workspaceSlug },
		query: { cursor: after, size: 20 },
	});
	const list = useQuery({
		...listOptions,
		refetchInterval: reviewRefetchInterval(({ content }: CursorPageDtoMyReview) =>
			content.some(({ status }) => isActiveReview(status)),
		),
	});
	useQueryReadRefusal(listOptions.queryKey, list.isError, list.error);
	const [reviewId, itemId] = review?.split("/") ?? [];
	const options = getOwnItemEvaluationTraceOptions({
		path: { workspaceSlug, itemId: itemId ?? "" },
		query: { reviewId: reviewId ?? "" },
	});
	const detail = useQuery({
		...options,
		enabled: review !== undefined && !refused(list),
		staleTime: 0,
		gcTime: 0,
		refetchInterval: reviewRefetchInterval(({ live }: FollowedItemTrace) =>
			isActiveReview(live.status),
		),
	});
	useQueryReadRefusal(options.queryKey, detail.isError, detail.error);
	const active = detail.data !== undefined && isActiveReview(detail.data.live.status);
	useInvalidateOnSettle(reviewId, active, [listOptions.queryKey]);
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
				profile={
					reviewId !== undefined && practicesEnabled === true ? (
						<InlineLink
							tone="action"
							render={<ReviewLink workspaceSlug={workspaceSlug} reviewId={reviewId} />}
						>
							Open checks and evidence
						</InlineLink>
					) : undefined
				}
			/>
		</PageSectionContext>
	);
}
