import { useInfiniteQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { listReviewFeedbackInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { FeedbackListPage } from "@/areas/reviews/admin/practice-reviews/FeedbackListPage";
import { practiceReviewsHead } from "@/areas/reviews/admin/practice-reviews/review-levels";
import {
	type FeedbackSearch,
	feedbackQuery,
	feedbackSearchSchema,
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
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/feedback",
)({
	validateSearch: feedbackSearchSchema,
	head: practiceReviewsHead(PAGE_LABELS["sent-feedback"]),
	component: FeedbackListRoute,
});

function FeedbackListRoute() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const updateSearch = (patch: Partial<FeedbackSearch>) => {
		void setSearch((previous) => ({ ...previous, ...patch }), { replace: true });
	};

	const listOptions = listReviewFeedbackInfiniteOptions({
		path: { workspaceSlug },
		query: feedbackQuery(search, REVIEW_PAGE_SIZE),
	});
	const feedbackQueryResult = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
		placeholderData: keepSameWorkspace(workspaceSlug),
	});
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, feedbackQueryResult.fetchStatus);
	useQueryReadRefusal(listOptions.queryKey, feedbackQueryResult.isError, feedbackQueryResult.error);
	const { groups, practices } = useReviewScopeSources(workspaceSlug);

	const record = useScopeRecordFilter(workspaceSlug, search);

	return (
		<FeedbackListPage
			record={record}
			search={search}
			onSearchChange={updateSearch}
			feedback={pagedListState(feedbackQueryResult, (feedback) => feedback.id, pausedNextPage)}
			groups={groups}
			practices={practices}
		/>
	);
}
