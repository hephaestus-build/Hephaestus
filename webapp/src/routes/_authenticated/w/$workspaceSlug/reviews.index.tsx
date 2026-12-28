import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, redirect } from "@tanstack/react-router";
import { ChevronDownIcon } from "lucide-react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { getReviewQueueOptions, listReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/job-utils";
import { queueTotal } from "@/areas/reviews/admin/practice-reviews/review-queue";
import {
	ACTIVE_REVIEW_POLL_MS,
	REVIEW_PAGE_SIZE,
	type ReviewsSearch,
	allReviewsQuery,
	reviewsSearchSchema,
} from "@/areas/reviews/admin/practice-reviews/review-search";
import { ReviewQueueNow } from "@/areas/reviews/admin/practice-reviews/ReviewQueueNow";
import { ReviewRepositoryDialog } from "@/areas/reviews/admin/practice-reviews/ReviewRepositoryDialog";
import { ReviewsPage } from "@/areas/reviews/admin/practice-reviews/ReviewsPage";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { useReviewRepository } from "@/areas/reviews/hooks/use-review-repository";
import { useReviewScopeSources } from "@/areas/reviews/hooks/use-review-scope-sources";
import { useScopeRecordFilter } from "@/areas/reviews/hooks/use-scope-record-filter";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { TraceRefusalAlert } from "@/areas/reviews/practice-trace/TraceRefusalAlert";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { workspaceAdminHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { useSearchState } from "@/lib/search-params";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { loadedPages, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { ReviewDiagnostics } from "./admin/practices/reviews/-ReviewDiagnostics";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/reviews/")({
	validateSearch: reviewsSearchSchema,
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	beforeLoad: async ({ context, params }) => {
		if (context.administrationWorkspace !== undefined) {
			return;
		}
		const membership = await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
		if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
			throw redirect({ to: "/w/$workspaceSlug/work/reviews", params, replace: true });
		}
	},
	head: workspaceAdminHead(PAGE_LABELS["all-reviews"]),
	component: ReviewsRoute,
});

function ReviewsRoute() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const updateSearch = (patch: Partial<ReviewsSearch>) => {
		void setSearch((previous) => ({ ...previous, ...patch }), { replace: true });
	};
	const { groups, practices } = useReviewScopeSources(workspaceSlug);
	const listOptions = listReviewsInfiniteOptions({
		path: { workspaceSlug },
		query: allReviewsQuery(search, REVIEW_PAGE_SIZE),
	});
	const reviewsResult = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
		// A review can start while the list is open, also when none of its reviews is active.
		refetchInterval: (query) =>
			loadedPages(query.state.data).some((page) =>
				page.content.some((review) => isActiveReview(review.status)),
			)
				? ACTIVE_REVIEW_POLL_MS
				: BACKGROUND_POLL_MS,
	});
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, reviewsResult.fetchStatus);
	useQueryReadRefusal(listOptions.queryKey, reviewsResult.isError, reviewsResult.error);
	const reviews = pagedListState(reviewsResult, (row) => row.id, pausedNextPage);

	const review = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const repositoryReview = useReviewRepository(workspaceSlug);
	const record = useScopeRecordFilter(workspaceSlug, search);
	const queue = useQuery({
		...getReviewQueueOptions({ path: { workspaceSlug } }),
		refetchInterval: ACTIVE_REVIEW_POLL_MS,
	});
	const requested = repositoryReview.startedReviewId ?? review.accepted?.reviewId;

	return (
		<PageLayout>
			<PageHeader
				title="Reviews"
				actions={
					<DropdownMenu>
						<DropdownMenuTrigger render={<Button variant="outline" />}>
							Start a review <ChevronDownIcon aria-hidden data-icon="inline-end" />
						</DropdownMenuTrigger>
						<DropdownMenuContent align="end">
							<DropdownMenuItem
								render={
									<Link
										to="/w/$workspaceSlug/reviews/settings"
										params={{ workspaceSlug }}
										search={{ section: "past-work" }}
									/>
								}
							>
								Review past work
							</DropdownMenuItem>
							<DropdownMenuItem onSelect={repositoryReview.onOpen}>
								Review repository
							</DropdownMenuItem>
						</DropdownMenuContent>
					</DropdownMenu>
				}
			/>
			{(!queue.isSuccess || queueTotal(queue.data) > 0) && (
				<ReviewQueueNow
					workspaceSlug={workspaceSlug}
					state={panelState(queue, (data) => ({ status: "ready" as const, queue: data }))}
				/>
			)}
			<ReviewsPage
				workspaceSlug={workspaceSlug}
				search={search}
				onSearchChange={updateSearch}
				reviews={reviews}
				requestReview={{
					canRequest: (item) => REVIEWABLE_ON_DEMAND.has(item.kind),
					onRequest: (itemId) => {
						repositoryReview.forget();
						review.ask(itemId);
					},
					isRequesting: (itemId) => review.asking === itemId,
				}}
				// Any row may have asked; the new review may sit outside the filters or finish before a read.
				requestOutcome={
					<>
						{review.refusal && <TraceRefusalAlert refusal={review.refusal.outcome} />}
						{requested !== undefined && (
							<ReviewRequestedNotice
								review={
									<Link
										to="/w/$workspaceSlug/reviews/$reviewId"
										params={{ workspaceSlug, reviewId: requested }}
									/>
								}
							/>
						)}
					</>
				}
				groups={groups}
				practices={practices}
				record={record}
			/>
			<ReviewDiagnostics />
			<ReviewRepositoryDialog workspaceSlug={workspaceSlug} {...repositoryReview.dialog} />
		</PageLayout>
	);
}
