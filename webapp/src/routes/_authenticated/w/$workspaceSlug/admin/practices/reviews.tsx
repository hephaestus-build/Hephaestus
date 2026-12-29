import { useQuery } from "@tanstack/react-query";
import {
	createFileRoute,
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
	PRACTICE_REVIEWS_SEARCH_DEFAULTS,
	type PracticeReviewsSearch,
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
import { FeedbackSendingStatus } from "@/components/practice-vocabulary/FeedbackSendingStatus";
import { Skeleton } from "@/components/ui/skeleton";
import { useSearchState } from "@/lib/search-params";

import { PracticeReviewDrawer } from "./reviews/-PracticeReviewDrawer";
import { useReviewRecordDrawer } from "./reviews/-use-review-record-drawer";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/reviews")({
	validateSearch: practiceReviewsSearchSchema,
	// The range is the overview's, not the lists': a list has its own dates,
	// so the range is not carried to the tabs, and its default stays out of every address.
	search: {
		middlewares: [stripSearchParams<PracticeReviewsSearch>(PRACTICE_REVIEWS_SEARCH_DEFAULTS)],
	},
	head: practiceReviewsHead(PAGE_LABELS["practice-reviews"]),
	component: ReviewsLayoutRoute,
});

/** The tabs, the tracked record below them, and the sheets and the trace over them. */
function ReviewsLayoutRoute() {
	const { administrationWorkspace } = Route.useRouteContext();
	const { workspaceSlug } = Route.useParams();
	const drawer = useReviewRecordDrawer();
	// The selection is in every tab's own search, which this layout's schema does not declare.
	const selectionScope = useSearch({ strict: false, select: parseSelectionSearch });
	const selected = useReviewSelection(workspaceSlug, selectionScope);
	// The shared scope is in every tab's own search too; each tab's count reads what its link carries.
	const scope = useSearch({ strict: false, select: parseScopeSearch });
	const counts = useReviewTabCounts(workspaceSlug, scope);
	const setSearch = useSearchState();
	const matchRoute = useMatchRoute();
	const onOverview =
		matchRoute({ to: "/w/$workspaceSlug/admin/practices/reviews", params: { workspaceSlug } }) !==
		false;
	const onFeedback =
		matchRoute({
			to: "/w/$workspaceSlug/admin/practices/reviews/feedback",
			params: { workspaceSlug },
			includeSearch: false,
		}) !== false;

	return (
		<>
			<PracticeReviewsLayout
				workspaceSlug={workspaceSlug}
				entry={onFeedback ? "sent-feedback" : "practice-reviews"}
				counts={counts}
				description={onFeedback && <SendingStatus workspaceSlug={workspaceSlug} />}
				selection={
					selected.picked &&
					selected.selection && (
						<ReviewSelectionBar
							workspaceSlug={administrationWorkspace === undefined ? workspaceSlug : undefined}
							kind={selected.selection.kind}
							name={selected.name}
							trace={selected.trace}
							onClear={() => {
								void setSearch((previous) => ({ ...previous, ...selectionSearch(undefined) }), {
									replace: true,
								});
							}}
							note={onOverview ? "Not applied on the overview" : undefined}
						/>
					)
				}
			>
				<Outlet />
			</PracticeReviewsLayout>
			<PracticeReviewDrawer workspaceSlug={workspaceSlug} {...drawer} />
		</>
	);
}

/** Holds its two lines while the settings load, so the list below stays in place. */
function SendingStatus({ workspaceSlug }: { workspaceSlug: string }) {
	const path = { workspaceSlug };
	const practices = useQuery(getPracticeSettingsOptions({ path }));
	const feedback = useQuery(getFeedbackSettingsOptions({ path }));
	if (practices.isPending || feedback.isPending) {
		return <Skeleton className="h-10 w-full" />;
	}
	// The list does not depend on this sentence, so a failed read only leaves it out.
	if (practices.data === undefined || feedback.data === undefined) {
		return null;
	}
	return (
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
	);
}
