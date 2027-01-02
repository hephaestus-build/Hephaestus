import {
	createFileRoute,
	redirect,
	Outlet,
	stripSearchParams,
	useMatchRoute,
	useSearch,
} from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { useSearchState } from "@/lib/search-params";
import { PracticeReviewsLayout } from "@/modules/reviews/history/lists/PracticeReviewsLayout";
import { parseScopeSearch } from "@/modules/reviews/history/lists/review-search";
import { ReviewSelectionBar } from "@/modules/reviews/history/lists/ReviewSelectionBar";
import { useReviewTabCounts } from "@/modules/reviews/history/lists/use-review-tab-counts";
import { levelRecord } from "@/modules/reviews/history/review-layers";
import {
	PRACTICE_REVIEWS_SEARCH_DEFAULTS,
	type PracticeReviewsSearch,
	parsePracticeReviewLevels,
	practiceReviewsHead,
	practiceReviewsSearchSchema,
} from "@/modules/reviews/history/review-levels";
import { parseSelectionSearch, selectionSearch } from "@/modules/reviews/history/review-selection";

import { PracticeReviewDrawer } from "./reviews/-PracticeReviewDrawer";
import { useSelectedRecord } from "./reviews/-use-selected-record";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/reviews")({
	validateSearch: practiceReviewsSearchSchema,
	beforeLoad: ({ context, params, search }) => {
		// A nonmember instance admin can read the review records only inside administration.
		const front = parsePracticeReviewLevels(search.detail).at(-1);
		if (context.workspace && front?.kind === "item" && levelRecord(front)) {
			throw redirect({
				to: "/w/$workspaceSlug/work/items/$itemId",
				params: { workspaceSlug: params.workspaceSlug, itemId: front.id },
				hash: "reviews",
				replace: true,
			});
		}
	},
	// The range is the overview's, not the lists': a list has its own dates,
	// so the range is not carried to the tabs, and its default stays out of every address.
	search: {
		middlewares: [stripSearchParams<PracticeReviewsSearch>(PRACTICE_REVIEWS_SEARCH_DEFAULTS)],
	},
	head: practiceReviewsHead(PAGE_LABELS["all-reviews"]),
	component: ReviewsLayoutRoute,
});

const HEADING_ID = "practice-reviews-heading";

/** The tabs, the tracked record below them, and the sheets over them. */
function ReviewsLayoutRoute() {
	const { workspaceSlug } = Route.useParams();
	const { detail } = Route.useSearch();
	const stack = parsePracticeReviewLevels(detail);
	const controls = useDetailStack();
	// The selection is in every tab's own search, which this layout's schema does not declare.
	const selectionScope = useSearch({ strict: false, select: parseSelectionSearch });
	const selected = useSelectedRecord(workspaceSlug, selectionScope);
	// The shared scope is in every tab's own search too; each tab's count reads what its link carries.
	const scope = useSearch({ strict: false, select: parseScopeSearch });
	const setSearch = useSearchState();
	const matchRoute = useMatchRoute();
	const onPage = (to: "overview" | "checks" | "findings") =>
		matchRoute({
			to: `/w/$workspaceSlug/admin/practices/reviews/${to}`,
			params: { workspaceSlug },
			includeSearch: false,
		}) !== false;
	const onOverview = onPage("overview");
	// Checks and Findings read all work, and the overview is no list: a tracked record narrows none of them.
	const narrows = !onOverview && !onPage("checks") && !onPage("findings");
	// The overview has no tabs, so it needs no count.
	const counts = useReviewTabCounts(workspaceSlug, scope, !onOverview);
	return (
		<>
			<PracticeReviewsLayout
				workspaceSlug={workspaceSlug}
				overview={onOverview}
				counts={counts}
				headingId={HEADING_ID}
				selection={
					narrows &&
					selected.picked &&
					selected.selection && (
						<ReviewSelectionBar
							kind={selected.selection.kind}
							name={selected.name}
							onClear={() => {
								void setSearch((previous) => ({ ...previous, ...selectionSearch(undefined) }), {
									replace: true,
								});
							}}
						/>
					)
				}
			>
				<Outlet />
			</PracticeReviewsLayout>
			<PracticeReviewDrawer
				workspaceSlug={workspaceSlug}
				stack={stack}
				onClose={controls.close}
				removedFocusId={HEADING_ID}
			/>
		</>
	);
}
