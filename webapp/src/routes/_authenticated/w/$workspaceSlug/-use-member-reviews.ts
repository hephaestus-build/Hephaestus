import { useQuery } from "@tanstack/react-query";
import { millisecondsInDay } from "date-fns/constants";
import { useState } from "react";
import { listMemberReviewActivityOptions } from "@/api/@tanstack/react-query.gen";
import type { ActivityPeriod } from "@/areas/work/activity/activity-period";
import { ACTIVITY_RANGE_DEFS } from "@/areas/work/activity/activity-range";
import { dayStartInstant, dayAfterInstant } from "@/lib/date-range-search";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

// A workspace can have document reviews before its first repository, or no repository at all.
export function reviewWindow(period: ActivityPeriod, to: Date) {
	if (period.kind === "custom") {
		return { from: dayStartInstant(period.from), to: dayAfterInstant(period.to) };
	}
	const from =
		period.preset === "all"
			? new Date(0)
			: new Date(to.getTime() - ACTIVITY_RANGE_DEFS[period.preset].days * millisecondsInDay);
	return { from, to };
}

export function useMemberReviews(workspaceSlug: string, period: ActivityPeriod, enabled: boolean) {
	const [now] = useState(() => new Date());
	const options = listMemberReviewActivityOptions({
		path: { workspaceSlug },
		query: reviewWindow(period, now),
	});
	const reviews = useQuery({ ...options, enabled });
	useQueryReadRefusal(options.queryKey, reviews.isError, reviews.error);
	return reviews;
}
