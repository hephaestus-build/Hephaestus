import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, redirect } from "@tanstack/react-router";
import { ChevronDownIcon } from "lucide-react";
import { PracticeReviewsLayout } from "@/areas/reviews/admin/practice-reviews/PracticeReviewsLayout";
import { carriedScope } from "@/areas/reviews/admin/practice-reviews/review-scope";
import {
	parseSelectionSearch,
	selectionSearch,
} from "@/areas/reviews/admin/practice-reviews/review-selection";
import { ReviewSelectionBar } from "@/areas/reviews/admin/practice-reviews/ReviewSelectionBar";
import { useReviewSelection } from "@/areas/reviews/hooks/use-review-selection";
import { useReviewTabCounts } from "@/areas/reviews/hooks/use-review-tab-counts";
import { InlineLink } from "@/components/ui/inline-link";
import { supportsRepositoryReviews } from "@/lib/item-kinds";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { formatNumber } from "@/lib/numbers";

import {
	getWorkspaceOverviewOptions,
	listReviewsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/job-utils";
import {
	ACTIVE_REVIEW_POLL_MS,
	REVIEW_PAGE_SIZE,
	type ReviewsSearch,
	allReviewsQuery,
	reviewsSearchSchema,
} from "@/areas/reviews/admin/practice-reviews/review-search";
import { ReviewRepositoryDialog } from "@/areas/reviews/admin/practice-reviews/ReviewRepositoryDialog";
import { ReviewsPage } from "@/areas/reviews/admin/practice-reviews/ReviewsPage";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { useReviewRepository } from "@/areas/reviews/hooks/use-review-repository";
import { useReviewScopeSources } from "@/areas/reviews/hooks/use-review-scope-sources";
import { useScopeRecordFilter } from "@/areas/reviews/hooks/use-scope-record-filter";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { TraceRefusalAlert } from "@/areas/reviews/practice-trace/TraceRefusalAlert";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { workspaceAdminHead } from "@/lib/page-title";
import { useSearchState } from "@/lib/search-params";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { loadedPages, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { PracticeReviewDrawer } from "./admin/practices/reviews/-PracticeReviewDrawer";
import { useReviewRecordDrawer } from "./admin/practices/reviews/-use-review-record-drawer";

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
	const overview = useQuery(getWorkspaceOverviewOptions({ path: { workspaceSlug } }));
	const sources = overview.data?.integrations?.connected;
	const hasRepositorySource = sources === undefined || sources.some(supportsRepositoryReviews);
	const record = useScopeRecordFilter(workspaceSlug, search);
	const requested = repositoryReview.startedReviewId ?? review.accepted?.reviewId;
	const scope = carriedScope(search);
	const counts = useReviewTabCounts(workspaceSlug, scope);
	const selected = useReviewSelection(workspaceSlug, parseSelectionSearch(search));
	const drawer = useReviewRecordDrawer();

	return (
		<PracticeReviewsLayout
			workspaceSlug={workspaceSlug}
			counts={counts}
			selection={
				selected.picked &&
				selected.selection && (
					<ReviewSelectionBar
						kind={selected.selection.kind}
						name={selected.name}
						onClear={() => updateSearch(selectionSearch(undefined))}
						trace={selected.trace}
					/>
				)
			}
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
						{hasRepositorySource && (
							<DropdownMenuItem onSelect={repositoryReview.onOpen}>
								Review repository
							</DropdownMenuItem>
						)}
					</DropdownMenuContent>
				</DropdownMenu>
			}
		>
			<ReviewsPage
				workspaceSlug={workspaceSlug}
				search={search}
				onSearchChange={updateSearch}
				reviews={reviews}
				feedbackLink={
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/reviews/feedback"
								params={{ workspaceSlug }}
								search={scope}
							/>
						}
					>
						Feedback from these reviews
						{counts.feedback === undefined ? "" : ` (${formatNumber(counts.feedback)})`}
					</InlineLink>
				}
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
			<ReviewRepositoryDialog workspaceSlug={workspaceSlug} {...repositoryReview.dialog} />
			<PracticeReviewDrawer workspaceSlug={workspaceSlug} {...drawer} />
		</PracticeReviewsLayout>
	);
}
