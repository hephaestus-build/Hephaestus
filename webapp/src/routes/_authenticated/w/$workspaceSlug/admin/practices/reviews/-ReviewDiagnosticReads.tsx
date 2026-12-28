import { useQuery } from "@tanstack/react-query";
import { getRouteApi, useSearch } from "@tanstack/react-router";

import { listPracticesOptions } from "@/api/@tanstack/react-query.gen";
import { DeliveryBreakdownCard } from "@/areas/reviews/admin/practice-reviews/DeliveryBreakdownCard";
import {
	deliveryFailures,
	finishedInRange,
} from "@/areas/reviews/admin/practice-reviews/overview-counts";
import { PracticeCountsTable } from "@/areas/reviews/admin/practice-reviews/PracticeCountsTable";
import { rangeScope } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import {
	ALL_TIME,
	REVIEW_RANGE_DEFS,
	REVIEW_RANGE_OPTIONS,
	type ReviewRange,
	reviewRangeStart,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import type { OverviewRegionState } from "@/areas/reviews/admin/practice-reviews/review-states";
import { ReviewTimeCard } from "@/areas/reviews/admin/practice-reviews/ReviewTimeCard";
import {
	useDeliveryBreakdown,
	usePracticeReviewOverview,
	usePracticeReviewTiming,
	useSettleWhenReviewsFinish,
} from "@/areas/reviews/hooks/use-practice-review-overview";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { useNow } from "@/hooks/use-now";
import { useSearchState } from "@/lib/search-params";

const workspace = getRouteApi("/_authenticated/w/$workspaceSlug");
const reviewsRoute = getRouteApi("/_authenticated/w/$workspaceSlug/reviews/");

export function DiagnosticReads({ delivery }: { delivery: boolean }) {
	const { workspaceSlug } = workspace.useParams();
	const range = useSearch({ strict: false, select: (search) => search.range ?? "30d" });
	const setSearch = useSearchState();
	const now = useNow();
	const from = range === ALL_TIME ? undefined : reviewRangeStart(now, range);
	const overview = usePracticeReviewOverview(workspaceSlug, from);
	useSettleWhenReviewsFinish(workspaceSlug, overview);

	return (
		<>
			<RangeControls
				options={REVIEW_RANGE_OPTIONS}
				range={range}
				updating={overview.status === "ready" && overview.stale}
				onRangeChange={(next) => {
					void setSearch((previous) => ({ ...previous, range: next }), { replace: true });
				}}
			/>
			{overview.status === "error" ? (
				<QueryErrorAlert
					title="We could not load review activity"
					error={overview.error}
					pending={overview.pending}
					onRetry={overview.onRetry}
				/>
			) : (
				<DiagnosticContent delivery={delivery} overview={overview} from={from} range={range} />
			)}
		</>
	);
}

function DiagnosticContent({
	delivery,
	overview,
	from,
	range,
}: {
	delivery: boolean;
	overview: OverviewRegionState;
	from: Date | undefined;
	range: ReviewRange;
}) {
	return delivery ? (
		<DeliveryReads overview={overview} from={from} range={range} />
	) : (
		<ReviewActivityReads overview={overview} from={from} range={range} />
	);
}

function ReviewActivityReads({
	overview,
	from,
	range,
}: {
	overview: OverviewRegionState;
	from: Date | undefined;
	range: ReviewRange;
}) {
	const { workspaceSlug } = workspace.useParams();
	const search = reviewsRoute.useSearch();
	const setSearch = useSearchState();
	const now = useNow();
	const scope = from === undefined ? {} : rangeScope(from, now);
	const caption = REVIEW_RANGE_DEFS[range];
	const timing = usePracticeReviewTiming(workspaceSlug, from, overview);
	const practices = useQuery(listPracticesOptions({ path: { workspaceSlug } })).data;
	return (
		<>
			<ReviewTimeCard
				workspaceSlug={workspaceSlug}
				state={timing}
				label={caption.label}
				during={caption.during}
				finished={finishedInRange(overview, scope)}
			/>
			<PracticeCountsTable
				state={overview}
				practices={practices}
				filter={{
					groups: search.practicesGroup ?? [],
					showTurnedOff: search.showTurnedOff === true,
					sort: search.practicesSort ?? "ATTENTION",
					onChange: (patch) => {
						void setSearch(
							(previous) => ({
								...previous,
								...("groups" in patch && { practicesGroup: patch.groups }),
								...("showTurnedOff" in patch && {
									showTurnedOff: patch.showTurnedOff === true ? true : undefined,
								}),
								...("sort" in patch && {
									practicesSort: patch.sort === "BUSIEST" ? "BUSIEST" : undefined,
								}),
							}),
							{ replace: true },
						);
					},
				}}
			/>
		</>
	);
}

function DeliveryReads({
	overview,
	from,
	range,
}: {
	overview: OverviewRegionState;
	from: Date | undefined;
	range: ReviewRange;
}) {
	const { workspaceSlug } = workspace.useParams();
	const now = useNow();
	const scope = from === undefined ? {} : rangeScope(from, now);
	const { delivered, withheld } = useDeliveryBreakdown(workspaceSlug, scope, overview);
	return (
		<DeliveryBreakdownCard
			workspaceSlug={workspaceSlug}
			range={REVIEW_RANGE_DEFS[range]}
			scope={scope}
			overview={overview}
			delivered={delivered}
			withheld={withheld}
			failedDeliveries={deliveryFailures(scope, overview)}
		/>
	);
}
