import { expect, it } from "vitest";
import { activityPeriod } from "@/stories/overview-activity-fixtures";
import { runTimeline, alignReviewDates, mergeBreakdowns } from "./review-timeline";

it("keeps the dates aligned when conversations started before the first review", () => {
	const { overview } = activityPeriod("busy", "7d");
	const { activity } = activityPeriod("busy", "90d");
	const timeline = runTimeline(overview, activity, undefined, {});
	const aligned = alignReviewDates(overview, timeline);
	expect(aligned.bucket).toBe("WEEK");
	expect(aligned.buckets.map((b) => b.start)).toStrictEqual(timeline?.buckets.map((b) => b.start));
	expect(aligned.buckets[0]?.reviews).toBe(0);
	expect(aligned.buckets.reduce((n, r) => n + Number(r.reviews), 0)).toBe(12);
	expect(mergeBreakdowns(aligned.buckets).reviews?.RUNNING).toBe(2);
});

it("keeps each day on Activity even when mentoring began months before any reviews", () => {
	const { overview } = activityPeriod("busy", "7d");
	const { activity } = activityPeriod("busy", "90d");
	const timeline = runTimeline(overview, activity, undefined, { bucket: "DAY" });
	const aligned = alignReviewDates({ ...overview, buckets: [] }, timeline);
	expect(aligned.bucket).toBe("DAY");
	expect(aligned.buckets.length).toBeGreaterThan(31);
	expect(aligned.buckets[0]?.reviews).toBe(0);
});

it("includes tests requested before any run exists", () => {
	const { activity, overview } = activityPeriod("new", "today");
	const day = new Date("2025-01-01T00:00:00Z");
	const timeline = runTimeline(
		overview,
		{
			...activity,
			testDays: [
				{ day, amount: 1, queued: 1, running: 0, complete: 0, cancelled: 0, failed: 0, partial: 0 },
			],
		},
		undefined,
		{},
	);
	expect(timeline?.from).toStrictEqual(day);
	expect(timeline?.buckets[0]?.start).toStrictEqual(day);
});
