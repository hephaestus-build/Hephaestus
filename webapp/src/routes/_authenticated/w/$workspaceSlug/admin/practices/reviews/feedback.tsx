import { useInfiniteQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import {
	type FeedbackSearch,
	feedbackQuery,
	feedbackSearchSchema,
} from "@/app/reviews/feedback-search";
import { FeedbackListPage } from "@/app/reviews/FeedbackListPage";
import { usePracticeChoices } from "@/areas/learning/catalog/use-practice-choices";
import { reviewFeedbackPages } from "@/areas/mentoring/conversations/feedback/review-feedback-cache";
import { FEEDBACK_PAGE_SIZE } from "@/areas/reviews/runs/admin/feedback-filter";
import { scopeFacets } from "@/areas/reviews/runs/admin/practice-facet";
import { practiceReviewsHead } from "@/areas/reviews/runs/admin/review-levels";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import {
	pagedListState,
	useEarlierRows,
	usePausedNextPage,
} from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { useScopeRecordFilter } from "./-use-selected-record";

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

	const listOptions = reviewFeedbackPages(workspaceSlug, feedbackQuery(search, FEEDBACK_PAGE_SIZE));
	const earlierRows = useEarlierRows(listOptions.queryKey);
	const feedbackQueryResult = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
		placeholderData: earlierRows,
	});
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, feedbackQueryResult.fetchStatus);
	useQueryReadRefusal(listOptions.queryKey, feedbackQueryResult.isError, feedbackQueryResult.error);
	const { groups, practices } = scopeFacets(usePracticeChoices(workspaceSlug));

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
