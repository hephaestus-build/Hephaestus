import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { useState } from "react";

import { PracticeReviewsLayout } from "@/areas/reviews/admin/practice-reviews/PracticeReviewsLayout";
import { carriedScope } from "@/areas/reviews/admin/practice-reviews/review-scope";
import {
	parseSelectionSearch,
	selectionSearch,
} from "@/areas/reviews/admin/practice-reviews/review-selection";
import { ReviewSelectionBar } from "@/areas/reviews/admin/practice-reviews/ReviewSelectionBar";
import { ReviewWorkDialog } from "@/areas/reviews/admin/practice-reviews/ReviewWorkDialog";
import { StartReviewMenu } from "@/areas/reviews/admin/practice-reviews/StartReviewMenu";
import { useReviewSelection } from "@/areas/reviews/hooks/use-review-selection";
import { useReviewTabCounts } from "@/areas/reviews/hooks/use-review-tab-counts";
import { InlineLink } from "@/components/ui/inline-link";
import { supportsRepositoryReviews } from "@/lib/item-kinds";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { formatNumber } from "@/lib/numbers";
import { panelState } from "@/lib/panel-state";
import { getProviderLabel } from "@/lib/provider/provider-labels";

import {
	getWorkspaceOverviewOptions,
	listReviewItemsOptions,
	listReviewsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { practiceReviewsHead } from "@/areas/reviews/admin/practice-reviews/review-levels";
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
import { useReviewableWork } from "@/areas/reviews/hooks/use-reviewable-work";
import { useScopeRecordFilter } from "@/areas/reviews/hooks/use-scope-record-filter";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { TraceRefusalAlert } from "@/areas/reviews/practice-trace/TraceRefusalAlert";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { useSearchState } from "@/lib/search-params";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { loadedPages, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { requireReviewAdmin } from "./-review-admin-access";
import { PracticeReviewDrawer } from "./admin/practices/reviews/-PracticeReviewDrawer";
import { useReviewRecordDrawer } from "./admin/practices/reviews/-use-review-record-drawer";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/reviews/")({
	validateSearch: reviewsSearchSchema,
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	beforeLoad: async ({ context, params }) => requireReviewAdmin(context, params.workspaceSlug),
	head: practiceReviewsHead(PAGE_LABELS["all-reviews"]),
	component: ReviewsRoute,
});

function ReviewsRoute() {
	const { administrationWorkspace } = Route.useRouteContext();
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

	const { kinds, canRequest } = useReviewableWork();
	const [selection, choose] = useState<{ kind: string; page: number }>();
	const choice = kinds.find((option) => option.kind === selection?.kind);
	const items = useQuery({
		...listReviewItemsOptions({
			path: { workspaceSlug },
			query: { itemKind: choice?.kind, page: selection?.page, size: 10 },
		}),
		enabled: choice !== undefined,
	});
	const first = kinds[0];
	const review = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const repositoryReview = useReviewRepository(workspaceSlug);
	const overview = useQuery(getWorkspaceOverviewOptions({ path: { workspaceSlug } }));
	const sources = overview.data?.integrations?.connected;
	const hasRepositorySource =
		sources?.some(supportsRepositoryReviews) ??
		(kinds.length === 0 || kinds.some(({ provider }) => supportsRepositoryReviews(provider)));
	const record = useScopeRecordFilter(workspaceSlug, search);
	const requested = repositoryReview.startedReviewId ?? review.accepted?.reviewId;
	const scope = carriedScope(search);
	const counts = useReviewTabCounts(workspaceSlug, scope);
	const selected = useReviewSelection(workspaceSlug, parseSelectionSearch(search));
	const drawer = useReviewRecordDrawer();
	const front = drawer.stack.at(-1);

	return (
		<PracticeReviewsLayout workspaceSlug={workspaceSlug} counts={counts}>
			{selected.picked && selected.selection && (
				<ReviewSelectionBar
					workspaceSlug={administrationWorkspace === undefined ? workspaceSlug : undefined}
					kind={selected.selection.kind}
					name={selected.name}
					onClear={() => updateSearch(selectionSearch(undefined))}
					trace={selected.trace}
				/>
			)}
			<ReviewsPage
				traceInDrawer={administrationWorkspace !== undefined}
				startReview={
					<StartReviewMenu
						onWork={first && (() => choose({ kind: first.kind, page: 0 }))}
						onScan={hasRepositorySource ? repositoryReview.onOpen : undefined}
						pastWork={
							<Link
								to="/w/$workspaceSlug/reviews/settings"
								params={{ workspaceSlug }}
								search={{ section: "past-work" }}
							/>
						}
					/>
				}
				openReviewId={front?.kind === "review" ? front.id : undefined}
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
					canRequest,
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
			{choice && selection && (
				<ReviewWorkDialog
					kinds={Array.from(new Set(kinds.map((option) => option.kind)), (value) => {
						const labels = kinds
							.filter((option) => option.kind === value)
							.map(
								(option) =>
									`${getProviderLabel(option.provider, "Other provider")} · ${option.name.many}`,
							);
						return { value, label: labels.join(", ") };
					})}
					kind={choice.kind}
					page={selection.page}
					state={panelState(items, (data) => ({
						status: "ready" as const,
						items: data.content.filter((item) => item.kind === choice.kind && canRequest(item)),
						pages: data.totalPages,
					}))}
					onChange={(kind, page) => choose({ kind, page })}
					onRequest={(id) => {
						choose(undefined);
						repositoryReview.forget();
						review.ask(id);
					}}
					onClose={() => choose(undefined)}
				/>
			)}
			<ReviewRepositoryDialog workspaceSlug={workspaceSlug} {...repositoryReview.dialog} />
			<PracticeReviewDrawer workspaceSlug={workspaceSlug} {...drawer} />
		</PracticeReviewsLayout>
	);
}
