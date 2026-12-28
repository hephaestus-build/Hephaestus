import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import {
	getReviewOverviewOptions,
	listReviewResultsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { PracticeResultsSummary } from "@/areas/reviews/admin/practice-reviews/PracticeResultsSummary";
import { ResultsListPage } from "@/areas/reviews/admin/practice-reviews/ResultsListPage";
import { practiceReviewsHead } from "@/areas/reviews/admin/practice-reviews/review-levels";
import {
	type ResultsSearch,
	resultsQuery,
	resultsSearchSchema,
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
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/results",
)({
	validateSearch: resultsSearchSchema,
	head: practiceReviewsHead(PAGE_LABELS["review-observations"]),
	component: ResultsListRoute,
});

function ResultsListRoute() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const updateSearch = (patch: Partial<ResultsSearch>) => {
		void setSearch((previous) => ({ ...previous, ...patch }), { replace: true });
	};

	const listOptions = listReviewResultsInfiniteOptions({
		path: { workspaceSlug },
		query: resultsQuery(search, REVIEW_PAGE_SIZE),
	});
	const resultsQueryResult = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
	});
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, resultsQueryResult.fetchStatus);
	useQueryReadRefusal(listOptions.queryKey, resultsQueryResult.isError, resultsQueryResult.error);
	const { groups, practices } = useReviewScopeSources(workspaceSlug);
	const record = useScopeRecordFilter(workspaceSlug, search);
	const summaryPractice = onePracticeQuery(search);
	const summaryOption = practices.options.find((option) => option.value === summaryPractice);

	return (
		<ResultsListPage
			search={search}
			onSearchChange={updateSearch}
			results={pagedListState(resultsQueryResult, (result) => result.id, pausedNextPage)}
			groups={groups}
			practices={practices}
			record={record}
			summary={
				summaryPractice === undefined ? undefined : (
					<PracticeSummaryRead
						workspaceSlug={workspaceSlug}
						practiceSlug={summaryPractice}
						practiceName={summaryOption?.label}
						practiceId={summaryOption?.practiceId}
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
	practiceId,
	search,
}: {
	workspaceSlug: string;
	practiceSlug: string;
	practiceName: string | undefined;
	practiceId: string | undefined;
	search: ResultsSearch;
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
		<PracticeResultsSummary
			workspaceSlug={workspaceSlug}
			practiceId={practiceId}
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
