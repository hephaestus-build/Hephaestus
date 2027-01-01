import { useQuery } from "@tanstack/react-query";
import {
	createFileRoute,
	redirect,
	Link,
	Outlet,
	stripSearchParams,
	useMatchRoute,
	useSearch,
} from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import {
	getFeedbackSettingsOptions,
	getPracticeSettingsOptions,
} from "@/api/@tanstack/react-query.gen";
import { PracticeReviewsLayout } from "@/areas/reviews/admin/practice-reviews/PracticeReviewsLayout";
import {
	levelRecord,
	recordLevel,
	type RecordRef,
} from "@/areas/reviews/admin/practice-reviews/review-layers";
import {
	PRACTICE_REVIEWS_SEARCH_DEFAULTS,
	type PracticeReviewsSearch,
	parsePracticeReviewLevels,
	practiceReviewsHead,
	practiceReviewsSearchSchema,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import { parseScopeSearch } from "@/areas/reviews/admin/practice-reviews/review-search";
import {
	parseSelectionSearch,
	selectionSearch,
} from "@/areas/reviews/admin/practice-reviews/review-selection";
import { ReviewSelectionBar } from "@/areas/reviews/admin/practice-reviews/ReviewSelectionBar";
import { useReviewSelection } from "@/areas/reviews/hooks/use-review-selection";
import { useReviewTabCounts } from "@/areas/reviews/hooks/use-review-tab-counts";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { FeedbackSendingStatus } from "@/components/practice-vocabulary/FeedbackSendingStatus";
import { Skeleton } from "@/components/ui/skeleton";
import { useSearchState } from "@/lib/search-params";

import { PracticeReviewDrawer } from "./reviews/-PracticeReviewDrawer";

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

/** The tabs, the tracked record below them, and the sheets and the trace over them. */
function ReviewsLayoutRoute() {
	const { workspaceSlug } = Route.useParams();
	const { detail } = Route.useSearch();
	const stack = parsePracticeReviewLevels(detail);
	const controls = useDetailStack();
	// The selection is in every tab's own search, which this layout's schema does not declare.
	const selectionScope = useSearch({ strict: false, select: parseSelectionSearch });
	const selected = useReviewSelection(workspaceSlug, selectionScope);
	// The shared scope is in every tab's own search too; each tab's count reads what its link carries.
	const scope = useSearch({ strict: false, select: parseScopeSearch });
	const setSearch = useSearchState();
	const matchRoute = useMatchRoute();
	const onOverview =
		matchRoute({
			to: "/w/$workspaceSlug/admin/practices/reviews/overview",
			params: { workspaceSlug },
			includeSearch: false,
		}) !== false;
	// The overview has no tabs, so it needs no count.
	const counts = useReviewTabCounts(workspaceSlug, scope, !onOverview);
	const onFeedback =
		matchRoute({
			to: "/w/$workspaceSlug/admin/practices/reviews/feedback",
			params: { workspaceSlug },
			includeSearch: false,
		}) !== false;
	const openOverTrace = (record: RecordRef) => {
		const [trace, over] = stack;
		if (trace?.kind !== "trace") {
			return;
		}
		if (over === undefined) {
			void controls.push([recordLevel(record)]);
			return;
		}
		// The one level over the trace is swapped for the next record, not stacked on it: the sheet
		// over a trace is the deepest level.
		void setSearch(
			(previous) => ({
				...previous,
				detail: [detailStackKey(trace), detailStackKey(recordLevel(record))],
			}),
			{ state: true, replace: true },
		);
	};
	return (
		<>
			<PracticeReviewsLayout
				workspaceSlug={workspaceSlug}
				overview={onOverview}
				counts={counts}
				description={onFeedback && <SendingStatus workspaceSlug={workspaceSlug} />}
				headingId={HEADING_ID}
				selection={
					// The overview is no list, so a record tracked from a row narrows nothing there.
					!onOverview &&
					selected.picked &&
					selected.selection && (
						<ReviewSelectionBar
							kind={selected.selection.kind}
							name={selected.name}
							trace={selected.trace}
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
				onOpenOverTrace={openOverTrace}
				removedFocusId={HEADING_ID}
			/>
		</>
	);
}

/** Keeps two lines, loading or not, so the list below stays in place. */
function SendingStatus({ workspaceSlug }: { workspaceSlug: string }) {
	const path = { workspaceSlug };
	const practices = useQuery(getPracticeSettingsOptions({ path }));
	const feedback = useQuery(getFeedbackSettingsOptions({ path }));
	const loaded = practices.data !== undefined && feedback.data !== undefined;
	// The list does not depend on this sentence, so a failed read only leaves it out.
	if (!loaded && !practices.isPending && !feedback.isPending) {
		return null;
	}
	return (
		<div className="min-h-10">
			{loaded ? (
				<FeedbackSendingStatus
					deliveryStatus={feedback.data.deliveryStatus}
					settings={practices.data}
					settingsLink={
						<Link
							to="/w/$workspaceSlug/admin/practices/review"
							params={{ workspaceSlug }}
							search={{}}
						/>
					}
				/>
			) : (
				<Skeleton className="h-10 w-full" />
			)}
		</div>
	);
}
