import { useQueries } from "@tanstack/react-query";

import { countReviewFeedbackByLocationOptions } from "@/api/@tanstack/react-query.gen";
import type { FeedbackState, ReasonCount } from "@/api/types.gen";
import { DeliveryBreakdownCard } from "@/areas/reviews/admin/practice-reviews/DeliveryBreakdownCard";
import { deliveryFailures } from "@/areas/reviews/admin/practice-reviews/overview-counts";
import { rangeScope, scopeSearch } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import {
	ALL_TIME,
	REVIEW_RANGE_DEFS,
	REVIEW_RANGE_OPTIONS,
	type ReviewRange,
	reviewRangeStart,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import type { ReviewScope } from "@/areas/reviews/admin/practice-reviews/review-scope";
import { scopeQuery } from "@/areas/reviews/admin/practice-reviews/review-search";
import type { ReviewOverviewState } from "@/areas/reviews/admin/practice-reviews/review-states";
import {
	useDeliveryBreakdown,
	usePracticeReviewOverview,
	useSettleWhenReviewsFinish,
} from "@/areas/reviews/hooks/use-practice-review-overview";
import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { useNow } from "@/hooks/use-now";
import { utcDayWindow } from "@/lib/date-range-search";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { useSearchState } from "@/lib/search-params";

export function DeliveryBreakdown({
	workspaceSlug,
	range,
	feedbackScope,
}: {
	workspaceSlug: string;
	range: ReviewRange;
	feedbackScope: ReviewScope;
}) {
	const setSearch = useSearchState();
	const now = useNow();
	const from = range === ALL_TIME ? undefined : reviewRangeStart(now, range);
	const scope = {
		...(from === undefined ? {} : rangeScope(from, now)),
		feedbackScope: { ...feedbackScope, utc: from === undefined ? undefined : (true as const) },
	};
	const overview = usePracticeReviewOverview(workspaceSlug, from);
	useSettleWhenReviewsFinish(workspaceSlug, overview);
	const { delivered, withheld } = useDeliveryBreakdown(workspaceSlug, scope, overview);
	const search = scopeSearch(scope);
	const scoped = {
		...scopeQuery(search),
		...utcDayWindow(scope),
		itemId: search.itemId,
		itemKind: search.itemKind,
	};
	const counts = useQueries({
		queries: PUBLIC_STATES.map((state) =>
			countReviewFeedbackByLocationOptions({
				path: { workspaceSlug },
				query: { ...scoped, state: [state] },
			}),
		),
	});
	const countState = combinePanelStates(counts.map(queryLoadState));
	const [deliveredTotal, failedTotal, unconfirmedTotal, withheldTotal, rejectedTotal] = counts.map(
		(query) => sum(query.data),
	);
	let publicOverview: ReviewOverviewState = { status: "loading" };
	if (overview.status === "error") {
		publicOverview = overview;
	} else if (countState.status === "error") {
		publicOverview = countState;
	} else if (overview.status === "ready" && countState.status === "ready") {
		publicOverview = {
			...overview,
			overview: {
				...overview.overview,
				feedback: {
					ready: null,
					replaced: null,
					delivered: deliveredTotal ?? null,
					failed: failedTotal ?? null,
					unconfirmed: unconfirmedTotal ?? null,
					withheld: withheldTotal ?? null,
					rejected: rejectedTotal ?? null,
				},
			},
		};
	}

	return (
		<Section
			title={`Delivery breakdown · ${REVIEW_RANGE_DEFS[range].label}`}
			id="delivery-breakdown"
			description="Feedback on the work by place and reason. Dates use UTC."
		>
			<RangeControls
				options={REVIEW_RANGE_OPTIONS}
				range={range}
				updating={overview.status === "ready" && overview.stale}
				onRangeChange={(next) => {
					void setSearch((previous) => ({ ...previous, range: next }), { replace: true });
				}}
			/>
			{publicOverview.status === "error" ? (
				<QueryErrorAlert title="We could not load delivery trends" {...publicOverview} />
			) : (
				<DeliveryBreakdownCard
					workspaceSlug={workspaceSlug}
					range={REVIEW_RANGE_DEFS[range]}
					scope={scope}
					overview={publicOverview}
					delivered={delivered}
					withheld={withheld}
					failedDeliveries={deliveryFailures(scope, publicOverview)}
				/>
			)}
		</Section>
	);
}

const PUBLIC_STATES = [
	"DELIVERED",
	"FAILED",
	"UNCONFIRMED",
	"WITHHELD",
	"REJECTED",
] as const satisfies readonly FeedbackState[];

function sum(rows: ReasonCount[] | undefined) {
	return rows?.reduce((total, row) => total + row.count, 0);
}
