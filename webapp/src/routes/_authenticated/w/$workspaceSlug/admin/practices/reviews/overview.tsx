import { useQuery } from "@tanstack/react-query";
import { createFileRoute, redirect } from "@tanstack/react-router";
import { useModelBindings } from "@/modules/ai/models/assignments/use-model-bindings";

import { listPracticesOptions } from "@/api/@tanstack/react-query.gen";
import { DeliveryOverview } from "@/app/reviews/DeliveryOverview";
import {
	usePracticeReviewOverview,
	usePracticeReviewQueue,
	usePracticeReviewTiming,
	usePreviousReviewPeriod,
	useSettleWhenReviewsFinish,
} from "@/areas/reviews/hooks/use-practice-review-overview";
import { PracticeReviewOverviewPage } from "@/areas/reviews/runs/admin/PracticeReviewOverviewPage";
import { rangeToRestore, rememberRange } from "@/areas/reviews/runs/admin/remembered-range";
import { practiceReviewsHead } from "@/areas/reviews/runs/admin/review-levels";
import { rangeScope } from "@/areas/reviews/runs/admin/review-outcomes";
import { ALL_TIME, reviewRangeStart } from "@/areas/reviews/runs/admin/review-range";
import { overviewSearchSchema } from "@/areas/reviews/runs/admin/review-search";
import { useDeliveryBreakdown } from "@/areas/reviews/runs/admin/use-delivery-breakdown";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { reviewReadinessTone } from "@/domain/reviews/review-readiness";
import { ReviewReadinessBanner } from "@/domain/reviews/ReviewReadinessBanner";
import { useNow } from "@/lib/hooks/use-now";
import { useSearchState } from "@/lib/search-params";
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
	const delivery = useDeliveryBreakdown(workspaceSlug, scope, overview);
	const timing = usePracticeReviewTiming(workspaceSlug, from, overview);
	const queue = usePracticeReviewQueue(workspaceSlug, overview);
	useSettleWhenReviewsFinish(workspaceSlug, overview);
	const readiness = useReviewReadiness(workspaceSlug, useModelBindings(workspaceSlug));
	const practices = useQuery(listPracticesOptions({ path: { workspaceSlug } })).data;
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
			renderDelivery={(figures) => <DeliveryOverview {...figures} {...delivery} />}
			timing={timing}
			queue={queue}
			practices={practices}
			practicesFilter={{
				groups: search.practicesGroup ?? [],
				showTurnedOff: search.showTurnedOff === true,
				sort: search.practicesSort ?? "ATTENTION",
				onChange: (patch) => {
					void setSearch(
						(previous) => ({
							...previous,
							...("groups" in patch && {
								practicesGroup:
									patch.groups !== undefined && patch.groups.length > 0 ? patch.groups : undefined,
							}),
							...("showTurnedOff" in patch && {
								showTurnedOff: patch.showTurnedOff === true ? (true as const) : undefined,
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
