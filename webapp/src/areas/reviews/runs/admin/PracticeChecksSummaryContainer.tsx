import { useQuery } from "@tanstack/react-query";

import { getReviewOverviewOptions } from "@/api/@tanstack/react-query.gen";
import { dateRangeLabel } from "@/components/patterns/results/DateRangeFacet";
import { toDateRange, utcDayWindow } from "@/lib/date-range-search";
import { panelState } from "@/lib/panel-state";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";

import { PracticeChecksSummary } from "./PracticeChecksSummary";

/** What the checks of one practice said over the days that the list shows. */
export function PracticeChecksSummaryContainer({
	workspaceSlug,
	practiceSlug,
	practiceName,
	days,
}: {
	workspaceSlug: string;
	practiceSlug: string;
	practiceName: string | undefined;
	days: Parameters<typeof utcDayWindow>[0];
}) {
	const window = utcDayWindow(days);
	const query = useQuery({
		...getReviewOverviewOptions({
			path: { workspaceSlug },
			query: {
				...(window.from === undefined ? { allTime: true } : { from: window.from }),
				to: window.to,
			},
		}),
		placeholderData: keepSameSubject({ workspaceSlug }),
	});
	const range = toDateRange(days);
	return (
		<PracticeChecksSummary
			workspaceSlug={workspaceSlug}
			practiceSlug={practiceSlug}
			practiceName={practiceName}
			rangeLabel={(range && dateRangeLabel(range)) ?? "All time"}
			counts={panelState(query, (overview) => ({
				status: "ready" as const,
				stale: query.isPlaceholderData,
				counts: overview.practices.find((counts) => counts.practiceSlug === practiceSlug),
			}))}
		/>
	);
}
