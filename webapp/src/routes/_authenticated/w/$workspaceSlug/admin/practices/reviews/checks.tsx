import { createFileRoute } from "@tanstack/react-router";
import { PracticeChecksSummaryContainer } from "@/areas/reviews/runs/admin/PracticeChecksSummaryContainer";
import { useCheckList } from "@/areas/reviews/runs/use-check-list";

import { usePracticeChoices } from "@/areas/learning/catalog/use-practice-choices";
import { ChecksListPage } from "@/areas/reviews/runs/admin/ChecksListPage";
import { scopeFacets } from "@/areas/reviews/runs/admin/practice-facet";
import { practiceReviewsHead } from "@/areas/reviews/runs/admin/review-levels";
import {
	type ChecksSearch,
	checksQuery,
	checksSearchSchema,
	onePracticeQuery,
	REVIEW_PAGE_SIZE,
} from "@/areas/reviews/runs/admin/review-search";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";

import { useScopeRecordFilter } from "./-use-selected-record";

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

	const checks = useCheckList(workspaceSlug, checksQuery(search, REVIEW_PAGE_SIZE));
	const { groups, practices } = scopeFacets(usePracticeChoices(workspaceSlug));
	const record = useScopeRecordFilter(workspaceSlug, search);
	const summaryPractice = onePracticeQuery(search);

	return (
		<ChecksListPage
			search={search}
			onSearchChange={updateSearch}
			checks={checks}
			groups={groups}
			practices={practices}
			record={record}
			summary={
				summaryPractice === undefined ? undefined : (
					<PracticeChecksSummaryContainer
						workspaceSlug={workspaceSlug}
						practiceSlug={summaryPractice}
						practiceName={
							practices.options.find((option) => option.value === summaryPractice)?.label
						}
						days={search}
					/>
				)
			}
		/>
	);
}
