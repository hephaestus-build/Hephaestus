import { useQuery, type UseQueryResult } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { z } from "zod";

import {
	getOwnItemTraceOptions,
	listMyReviewsOptions,
	listMyReviewCallsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { CursorPageDtoMyReview, FollowedItemTrace } from "@/api/types.gen";
import { reviewRefetchInterval } from "@/areas/reviews/hooks/review-refetch-interval";
import { useMyReviewCallDetail } from "@/areas/reviews/hooks/use-review-call-detail";
import { MyReviewsPage } from "@/areas/reviews/my-reviews/MyReviewsPage";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { useInvalidateOnSettle } from "@/hooks/use-invalidate-on-settle";
import { useWorkspaceFeatures } from "@/hooks/use-workspace-features";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";
import { lastReadState, panelState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useSearchPatch } from "@/lib/search-params";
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
	const options = getOwnItemTraceOptions({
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
	const callsOptions = listMyReviewCallsOptions({
		path: { workspaceSlug, reviewId: reviewId ?? "" },
		query: { itemId: itemId ?? "" },
	});
	const calls = useQuery({
		...callsOptions,
		enabled: detail.data !== undefined && !refused(detail) && !refused(list),
		staleTime: 0,
		gcTime: 0,
		refetchInterval: reviewRefetchInterval(() => active),
	});
	useQueryReadRefusal(callsOptions.queryKey, calls.isError, calls.error);
	const callDetail = useMyReviewCallDetail(
		{ workspaceSlug, reviewId: reviewId ?? "", itemId: itemId ?? "" },
		calls.data?.reviewId === reviewId && !refused(calls) && !refused(detail) && !refused(list)
			? calls.data?.calls
			: undefined,
	);
	useInvalidateOnSettle(reviewId, active, [listOptions.queryKey, callsOptions.queryKey]);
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
				callDetail={callDetail}
				calls={lastReadState(calls, (journal) =>
					journal.reviewId === reviewId
						? { status: "ready" as const, journal }
						: { status: "loading" as const },
				)}
				runs={trace?.runs.map((run, index) => (
					<Link
						key={run.run}
						to="/w/$workspaceSlug/my-reviews/$review/runs/$run"
						params={{ workspaceSlug, review: trace.review.id, run: run.run }}
					>
						{trace.runs.length === 1 ? "Open Run" : `Open Run ${index + 1}`}
					</Link>
				))}
				profile={
					reviewId !== undefined && practicesEnabled === true ? (
						<ReviewLink workspaceSlug={workspaceSlug} reviewId={reviewId}>
							Open observations and evidence
						</ReviewLink>
					) : undefined
				}
			/>
		</PageSectionContext>
	);
}
