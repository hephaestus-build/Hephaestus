import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { Link, createFileRoute } from "@tanstack/react-router";
import { useState } from "react";

import {
	getFeedbackByPracticeOptions,
	getReviewOverviewOptions,
	getMentoringDeliverySummaryOptions,
	listMentoringCommentsInfiniteOptions,
	listReviewFeedbackInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { FeedbackByPractice } from "@/areas/reviews/admin/mentoring/FeedbackByPractice";
import { FeedbackSummary } from "@/areas/reviews/admin/mentoring/FeedbackSummary";
import { WorkComments } from "@/areas/reviews/admin/mentoring/WorkComments";
import { hasFeedbackFilter } from "@/areas/reviews/admin/practice-reviews/FeedbackFilters";
import { FeedbackListPage } from "@/areas/reviews/admin/practice-reviews/FeedbackListPage";
import { practiceReviewsHead } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { rangeScope } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import {
	ALL_TIME,
	UTC_DAY_MS,
	REVIEW_RANGES,
	REVIEW_RANGE_OPTIONS,
	type ReviewRange,
	reviewRangeStart,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { carriedScope, readScope } from "@/areas/reviews/admin/practice-reviews/review-scope";
import {
	type FeedbackSearch,
	feedbackQuery,
	feedbackSearchSchema,
	REVIEW_PAGE_SIZE,
} from "@/areas/reviews/admin/practice-reviews/review-search";
import {
	usePreviousReviewPeriod,
	usePracticeReviewOverview,
	useDeliveryBreakdown,
} from "@/areas/reviews/hooks/use-practice-review-overview";
import { useReviewScopeSources } from "@/areas/reviews/hooks/use-review-scope-sources";
import { useReviewTabCounts } from "@/areas/reviews/hooks/use-review-tab-counts";
import { useScopeRecordFilter } from "@/areas/reviews/hooks/use-scope-record-filter";
import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { formatNumber } from "@/lib/numbers";
import { panelState } from "@/lib/panel-state";
import { useSearchState } from "@/lib/search-params";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/feedback",
)({
	validateSearch: feedbackSearchSchema,
	head: practiceReviewsHead(PAGE_LABELS["sent-feedback"]),
	component: FeedbackListRoute,
});

function FeedbackListRoute() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const now = useNow();
	const range = REVIEW_RANGES.find((option) => {
		if (option === ALL_TIME) {
			return search.from === undefined && search.to === undefined;
		}
		const dates = rangeScope(reviewRangeStart(now, option), now);
		return search.utcDates === true && search.from === dates.from && search.to === dates.to;
	});
	const narrowed = hasFeedbackFilter({
		...search,
		from: undefined,
		to: undefined,
		utcDates: undefined,
	});
	const counts = useReviewTabCounts(workspaceSlug, readScope(search));
	const { size: _size, ...query } = feedbackQuery(search, REVIEW_PAGE_SIZE);
	const activityOptions = getFeedbackByPracticeOptions({ path: { workspaceSlug }, query });
	const activity = useQuery(activityOptions);
	useQueryReadRefusal(activityOptions.queryKey, activity.isError, activity.error);
	const setSearch = useSearchState();
	const updateSearch = (patch: Partial<FeedbackSearch>) => {
		void setSearch((previous) => ({ ...previous, ...patch }), { replace: true });
	};

	const summaryOptions = getMentoringDeliverySummaryOptions({ path: { workspaceSlug } });
	const summary = useQuery(summaryOptions);
	useQueryReadRefusal(summaryOptions.queryKey, summary.isError, summary.error);
	const [weeksOpen, setWeeksOpen] = useState(false);
	const report = summary.data;
	const days = useQuery({
		...getReviewOverviewOptions({
			path: { workspaceSlug },
			query: {
				from: report === undefined ? undefined : new Date(report.from.getTime() - 7 * UTC_DAY_MS),
				to: report?.to,
				liveOnly: true,
			},
		}),
		enabled: weeksOpen && report !== undefined,
	});
	const commentOptions = listMentoringCommentsInfiniteOptions({
		path: { workspaceSlug },
		query: {
			failed: search.failedComments,
			reason: search.commentReason,
			postedFrom: search.postedFrom === undefined ? undefined : new Date(search.postedFrom),
			postedTo: search.postedTo === undefined ? undefined : new Date(search.postedTo),
			size: REVIEW_PAGE_SIZE,
		},
	});
	const comments = useInfiniteQuery({ ...commentOptions, ...offsetPageParams });
	const commentPause = usePausedNextPage(commentOptions.queryKey, comments.fetchStatus);
	useQueryReadRefusal(commentOptions.queryKey, comments.isError, comments.error);
	const listOptions = listReviewFeedbackInfiniteOptions({
		path: { workspaceSlug },
		query: feedbackQuery(search, REVIEW_PAGE_SIZE),
	});
	const feedbackQueryResult = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
	});
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, feedbackQueryResult.fetchStatus);
	useQueryReadRefusal(listOptions.queryKey, feedbackQueryResult.isError, feedbackQueryResult.error);
	const { groups, practices } = useReviewScopeSources(workspaceSlug);

	const record = useScopeRecordFilter(workspaceSlug, search);

	const byPractice = panelState(activity, (weeks) => ({ status: "ready" as const, weeks }));
	const onRangeChange = (next: ReviewRange) => {
		const period = next === ALL_TIME ? undefined : rangeScope(reviewRangeStart(now, next), now);
		updateSearch({ from: period?.from, to: period?.to, utcDates: period?.utcDates });
	};
	return (
		<>
			{narrowed || range === undefined ? (
				<>
					<RangeControls
						options={REVIEW_RANGE_OPTIONS}
						range={range}
						onRangeChange={onRangeChange}
						updating={activity.isLoading}
					/>
					<FeedbackByPractice workspaceSlug={workspaceSlug} search={search} state={byPractice} />
				</>
			) : (
				<WorkspaceFeedback
					workspaceSlug={workspaceSlug}
					range={range}
					now={now}
					activity={byPractice}
					search={search}
					onRangeChange={onRangeChange}
				/>
			)}
			<Section
				title="Feedback"
				id="feedback-history"
				actions={
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/reviews"
								params={{ workspaceSlug }}
								search={carriedScope(search)}
							/>
						}
					>
						Reviews behind this feedback
						{counts.reviews === undefined ? "" : ` (${formatNumber(counts.reviews)})`}
					</InlineLink>
				}
			>
				<FeedbackListPage
					record={record}
					search={search}
					onSearchChange={updateSearch}
					feedback={pagedListState(feedbackQueryResult, (feedback) => feedback.id, pausedNextPage)}
					groups={groups}
					practices={practices}
				/>
			</Section>
			<WorkComments
				onWeeksOpen={setWeeksOpen}
				days={panelState(days, (overview) => ({
					status: "ready" as const,
					buckets: overview.buckets,
				}))}
				workspaceSlug={workspaceSlug}
				search={search}
				onChange={updateSearch}
				summary={panelState(summary, (value) => ({ status: "ready" as const, report: value }))}
				comments={pagedListState(comments, (row) => row.id, commentPause)}
			/>
		</>
	);
}

function WorkspaceFeedback({
	workspaceSlug,
	range,
	now,
	...props
}: Pick<
	React.ComponentProps<typeof FeedbackSummary>,
	"activity" | "search" | "onRangeChange" | "workspaceSlug"
> & { range: ReviewRange; now: number }) {
	const from = range === ALL_TIME ? undefined : reviewRangeStart(now, range);
	const scope = from === undefined ? {} : rangeScope(from, now);
	const overview = usePracticeReviewOverview(workspaceSlug, from, true);
	const previous = usePreviousReviewPeriod(workspaceSlug, from, range, true);
	const delivery = useDeliveryBreakdown(workspaceSlug, scope, overview);
	return (
		<FeedbackSummary
			{...props}
			{...delivery}
			previous={previous}
			workspaceSlug={workspaceSlug}
			range={range}
			scope={scope}
			overview={overview}
		/>
	);
}
