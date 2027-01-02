import { createFileRoute, redirect } from "@tanstack/react-router";
import { useModelBindings } from "@/modules/ai/models/assignments/use-model-bindings";

import { DeliveryOverview } from "@/app/reviews/DeliveryOverview";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useNow } from "@/lib/hooks/use-now";
import { useSearchState } from "@/lib/search-params";
import { usePracticeChoices } from "@/modules/learning/entry/use-practice-choices";
import { useDeliveredByTool } from "@/modules/mentoring/conversations/feedback/delivery/use-delivered-by-tool";
import { overviewSearchSchema } from "@/modules/reviews/history/lists/review-search";
import { PracticeReviewOverviewPage } from "@/modules/reviews/history/overview/PracticeReviewOverviewPage";
import { rangeToRestore, rememberRange } from "@/modules/reviews/history/overview/remembered-range";
import { ALL_TIME, reviewRangeStart } from "@/modules/reviews/history/overview/review-range";
import {
	usePracticeReviewOverview,
	usePracticeReviewQueue,
	usePracticeReviewTiming,
	usePreviousReviewPeriod,
	useSettleWhenReviewsFinish,
} from "@/modules/reviews/history/overview/use-practice-review-overview";
import { practiceReviewsHead } from "@/modules/reviews/history/review-levels";
import { rangeScope } from "@/modules/reviews/history/review-outcomes";
import { reviewReadinessTone } from "@/modules/reviews/triggers/review-readiness";
import { ReviewReadinessBanner } from "@/modules/reviews/triggers/ReviewReadinessBanner";
import { useReviewReadiness } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/-use-review-readiness";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/overview",
)({
	// The overview narrows by none of the scope of the lists. Its links to a list give their own.
	validateSearch: overviewSearchSchema,
	// The range chosen on the overview is kept while the browser tab is open, so coming back from a
	// list, whose links do not carry it, restores it. An address that names a range wins.
	beforeLoad: ({ location, params, search }) => {
		const restored = rangeToRestore(params.workspaceSlug, location.searchStr, search.range);
		if (restored === undefined) {
			rememberRange(params.workspaceSlug, search.range);
			return;
		}
		throw redirect({
			to: "/w/$workspaceSlug/admin/practices/reviews/overview",
			params,
			search: (previous) => ({ ...previous, range: restored }),
			replace: true,
		});
	},
	head: practiceReviewsHead(PAGE_LABELS["practice-reviews"]),
	component: PracticeReviewOverviewRoute,
});

function PracticeReviewOverviewRoute() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const { range } = search;
	const setSearch = useSearchState();
	const nowMs = useNow();
	// All time has no first day: the server starts at the first review, and the lists open unbounded.
	const from = range === ALL_TIME ? undefined : reviewRangeStart(nowMs, range);
	const scope = from === undefined ? {} : rangeScope(from, nowMs);
	const overview = usePracticeReviewOverview(workspaceSlug, from);
	const previousPeriod = usePreviousReviewPeriod(workspaceSlug, from, range);
	const delivered = useDeliveredByTool(workspaceSlug, scope, overview);
	const timing = usePracticeReviewTiming(workspaceSlug, from, overview);
	const queue = usePracticeReviewQueue(workspaceSlug, overview);
	useSettleWhenReviewsFinish(workspaceSlug, overview);
	const readiness = useReviewReadiness(workspaceSlug, useModelBindings(workspaceSlug));
	const practices = usePracticeChoices(workspaceSlug).data;
	// Stated only while reviews are not known to run: a working workspace is not told so on every visit.
	const stopped =
		readiness !== undefined && !["ready", "checking"].includes(reviewReadinessTone(readiness));

	return (
		<PracticeReviewOverviewPage
			workspaceSlug={workspaceSlug}
			range={range}
			onRangeChange={(next) => {
				// Kept before the address changes, since the default leaves the address without one.
				rememberRange(workspaceSlug, next);
				void setSearch((previous) => ({ ...previous, range: next }), {
					state: true,
					replace: true,
				});
			}}
			scope={scope}
			overview={overview}
			previous={previousPeriod}
			renderDelivery={(figures) => <DeliveryOverview {...figures} delivered={delivered} />}
			timing={timing}
			queue={queue}
			practices={practices}
			practicesFilter={{
				showArchived: search.showArchived === true,
				sort: search.practicesSort ?? "ATTENTION",
				onChange: (patch) => {
					void setSearch(
						(previous) => ({
							...previous,
							...("showArchived" in patch && {
								showArchived: patch.showArchived === true ? (true as const) : undefined,
							}),
							...("sort" in patch && {
								practicesSort: patch.sort === "BUSIEST" ? ("BUSIEST" as const) : undefined,
							}),
						}),
						{ replace: true },
					);
				},
			}}
			banner={
				stopped && <ReviewReadinessBanner workspaceSlug={workspaceSlug} readiness={readiness} />
			}
		/>
	);
}
