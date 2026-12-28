import { expect, it } from "vitest";
import { activityPeriod } from "./overview-activity-fixtures";
import { runTimeline, alignReviewDates, mergeBreakdowns } from "./review-timeline";

it("keeps the dates aligned when conversations started before the first review", () => {
	const { overview } = activityPeriod("busy", "7d");
	const { activity } = activityPeriod("busy", "90d");
	const timeline = runTimeline(overview, activity, undefined, {});
	const aligned = alignReviewDates(overview, timeline);
	expect(aligned.bucket).toBe("WEEK");
	expect(aligned.buckets.map((b) => b.start)).toStrictEqual(timeline?.buckets.map((b) => b.start));
	expect(aligned.buckets[0]?.reviews).toBe(0);
	expect(aligned.buckets.reduce((n, r) => n + Number(r.reviews), 0)).toBe(10);
	expect(mergeBreakdowns(aligned.buckets).reviews?.RUNNING).toBe(1);
});
