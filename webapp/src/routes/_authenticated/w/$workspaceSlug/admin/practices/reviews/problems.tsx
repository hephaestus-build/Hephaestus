import { createFileRoute } from "@tanstack/react-router";
import { useProblemList } from "@/areas/reviews/runs/use-problem-list";

import { usePracticeChoices } from "@/areas/learning/catalog/use-practice-choices";
import { scopeFacets } from "@/areas/reviews/runs/admin/practice-facet";
import { ProblemsListPage } from "@/areas/reviews/runs/admin/ProblemsListPage";
import { practiceReviewsHead } from "@/areas/reviews/runs/admin/review-levels";
import {
	type ProblemsSearch,
	problemsQuery,
	problemsSearchSchema,
	REVIEW_PAGE_SIZE,
} from "@/areas/reviews/runs/admin/review-search";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";

import { useScopeRecordFilter } from "./-use-selected-record";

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

	const problems = useProblemList(workspaceSlug, problemsQuery(search, REVIEW_PAGE_SIZE));
	const { groups, practices } = scopeFacets(usePracticeChoices(workspaceSlug));
	const record = useScopeRecordFilter(workspaceSlug, search);

	return (
		<ProblemsListPage
			search={search}
			onSearchChange={updateSearch}
			problems={problems}
			groups={groups}
			practices={practices}
			record={record}
		/>
	);
}
