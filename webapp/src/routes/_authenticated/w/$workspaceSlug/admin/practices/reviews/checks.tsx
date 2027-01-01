import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import {
	getReviewOverviewOptions,
	listReviewChecksInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { ChecksListPage } from "@/areas/reviews/admin/practice-reviews/ChecksListPage";
import { PracticeChecksSummary } from "@/areas/reviews/admin/practice-reviews/PracticeChecksSummary";
import { practiceReviewsHead } from "@/areas/reviews/admin/practice-reviews/review-levels";
import {
	type ChecksSearch,
	checksQuery,
	checksSearchSchema,
	onePracticeQuery,
	REVIEW_PAGE_SIZE,
} from "@/areas/reviews/admin/practice-reviews/review-search";
import { useReviewScopeSources } from "@/areas/reviews/hooks/use-review-scope-sources";
import { useScopeRecordFilter } from "@/areas/reviews/hooks/use-scope-record-filter";
import { dateRangeLabel } from "@/components/patterns/results/DateRangeFacet";
import { toDateRange, utcDayWindow } from "@/lib/date-range-search";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { panelState } from "@/lib/panel-state";
import { useSearchState } from "@/lib/search-params";
import {
	pagedListState,
	useEarlierRows,
	usePausedNextPage,
} from "@/runtime/tanstack-query/infinite-list";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/checks",
)({
	validateSearch: checksSearchSchema,
	head: practiceReviewsHead(PAGE_LABELS["review-checks"]),
	component: ResultsListRoute,
});

function ResultsListRoute() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const updateSearch = (patch: Partial<ChecksSearch>) => {
		void setSearch((previous) => ({ ...previous, ...patch }), { replace: true });
	};

	const listOptions = listReviewChecksInfiniteOptions({
		path: { workspaceSlug },
		query: checksQuery(search, REVIEW_PAGE_SIZE),
	});
	const earlierRows = useEarlierRows(listOptions.queryKey);
	const checksQueryResult = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
		placeholderData: earlierRows,
	});
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, checksQueryResult.fetchStatus);
	useQueryReadRefusal(listOptions.queryKey, checksQueryResult.isError, checksQueryResult.error);
	const { groups, practices } = useReviewScopeSources(workspaceSlug);
	const record = useScopeRecordFilter(workspaceSlug, search);
	const summaryPractice = onePracticeQuery(search);

	return (
		<ChecksListPage
			search={search}
			onSearchChange={updateSearch}
			checks={pagedListState(checksQueryResult, (check) => check.id, pausedNextPage)}
			groups={groups}
			practices={practices}
			record={record}
			summary={
				summaryPractice === undefined ? undefined : (
					<PracticeSummaryRead
						workspaceSlug={workspaceSlug}
						practiceSlug={summaryPractice}
						practiceName={
							practices.options.find((option) => option.value === summaryPractice)?.label
						}
						search={search}
					/>
				)
			}
		/>
	);
}

function PracticeSummaryRead({
	workspaceSlug,
	practiceSlug,
	practiceName,
	search,
}: {
	workspaceSlug: string;
	practiceSlug: string;
	practiceName: string | undefined;
	search: ChecksSearch;
}) {
	const window = utcDayWindow(search);
	const query = useQuery({
		...getReviewOverviewOptions({
			path: { workspaceSlug },
			query: {
				...(window.from === undefined ? { allTime: true } : { from: window.from }),
				to: window.to,
			},
		}),
		placeholderData: keepSameSubject({ workspaceSlug }),
	});
	const range = toDateRange(search);
	return (
		<PracticeChecksSummary
			workspaceSlug={workspaceSlug}
			practiceSlug={practiceSlug}
			practiceName={practiceName}
			rangeLabel={(range && dateRangeLabel(range)) ?? "All time"}
			counts={panelState(query, (overview) => ({
				status: "ready" as const,
				stale: query.isPlaceholderData,
				counts: overview.practices.find((counts) => counts.practiceSlug === practiceSlug),
			}))}
		/>
	);
}
