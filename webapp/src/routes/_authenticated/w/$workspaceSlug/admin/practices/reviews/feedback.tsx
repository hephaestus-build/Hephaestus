import { useInfiniteQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import {
	type FeedbackSearch,
	feedbackQuery,
	feedbackSearchSchema,
} from "@/app/reviews/feedback-search";
import { FeedbackListPage } from "@/app/reviews/FeedbackListPage";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { usePracticeChoices } from "@/modules/learning/entry/use-practice-choices";
import { FEEDBACK_PAGE_SIZE } from "@/modules/mentoring/conversations/feedback/delivery/feedback-filter";
import { reviewFeedbackPages } from "@/modules/mentoring/conversations/feedback/review-feedback-cache";
import { practiceFacet } from "@/modules/reviews/history/practice-facet";
import { practiceReviewsHead } from "@/modules/reviews/history/review-levels";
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
	const practices = practiceFacet(usePracticeChoices(workspaceSlug));

	const record = useScopeRecordFilter(workspaceSlug, search);

	return (
		<FeedbackListPage
			record={record}
			search={search}
			onSearchChange={updateSearch}
			feedback={pagedListState(feedbackQueryResult, (feedback) => feedback.id, pausedNextPage)}
			practices={practices}
		/>
	);
}
