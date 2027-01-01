import { useInfiniteQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { listReviewProblemsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { ProblemsListPage } from "@/areas/reviews/admin/practice-reviews/ProblemsListPage";
import { practiceReviewsHead } from "@/areas/reviews/admin/practice-reviews/review-levels";
import {
	type ProblemsSearch,
	problemsQuery,
	problemsSearchSchema,
	REVIEW_PAGE_SIZE,
} from "@/areas/reviews/admin/practice-reviews/review-search";
import { useReviewScopeSources } from "@/areas/reviews/hooks/use-review-scope-sources";
import { useScopeRecordFilter } from "@/areas/reviews/hooks/use-scope-record-filter";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { keepSameWorkspace } from "@/runtime/tanstack-query/keep-same-subject";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/problems",
)({
	validateSearch: problemsSearchSchema,
	head: practiceReviewsHead(PAGE_LABELS["review-problems"]),
	component: ProblemsListRoute,
});

function ProblemsListRoute() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const updateSearch = (patch: Partial<ProblemsSearch>) => {
		void setSearch((previous) => ({ ...previous, ...patch }), { replace: true });
	};

	const listOptions = listReviewProblemsInfiniteOptions({
		path: { workspaceSlug },
		query: problemsQuery(search, REVIEW_PAGE_SIZE),
	});
	const problemsQueryResult = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
		placeholderData: keepSameWorkspace(workspaceSlug),
	});
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, problemsQueryResult.fetchStatus);
	useQueryReadRefusal(listOptions.queryKey, problemsQueryResult.isError, problemsQueryResult.error);
	const { groups, practices } = useReviewScopeSources(workspaceSlug);
	const record = useScopeRecordFilter(workspaceSlug, search);

	return (
		<ProblemsListPage
			search={search}
			onSearchChange={updateSearch}
			problems={pagedListState(problemsQueryResult, (problem) => problem.id, pausedNextPage)}
			groups={groups}
			practices={practices}
			record={record}
		/>
	);
}
