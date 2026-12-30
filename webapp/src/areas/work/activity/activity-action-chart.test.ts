import { expect, it } from "vitest";
import type { ActivityAction } from "@/api/types.gen";
import { actionChart } from "./activity-action-chart";

it("keeps issued reviews and lifecycle totals separate across a partial UTC week", () => {
	const span = { from: new Date("2026-03-08T22:00Z"), to: new Date("2026-03-11T00:00Z") };
	const actions: ActivityAction[] = [
		{ kind: "PULL_REQUEST_OPENED", count: 5 },
		{ kind: "PULL_REQUEST_MERGED", count: 2 },
		{ kind: "REVIEW_APPROVED", count: 1 },
		{ kind: "REVIEW_CHANGES_REQUESTED", count: 2 },
		{ kind: "REVIEW_COMMENTED", count: 3 },
		{ kind: "CODE_COMMENTED", count: 4 },
		{ kind: "ISSUE_CLOSED", count: 7 },
	];
	const series = {
		days: [{ start: new Date("2026-03-10T00:00Z"), actions }],
		weeks: [{ start: new Date("2026-03-09T00:00Z"), actions }],
	};
	expect(
		actionChart(series, "reviews", "DAY", span).buckets.map((bucket) => bucket.count),
	).toStrictEqual([0, 0, 6]);
	expect(
		actionChart(series, "reviews", "WEEK", span).buckets.map((bucket) => bucket.count),
	).toStrictEqual([0, 6]);
	expect(actionChart(series, "pull-requests", "DAY", span).total).toBe(2);
	expect(actionChart(series, "issues", "WEEK", span).total).toBe(0);
});

it("creates no partial day for all time without history", () => {
	const end = new Date("2026-03-10T12:00Z");
	const chart = actionChart({ days: [], weeks: [] }, "reviews", "DAY", { from: end, to: end });
	expect(chart.buckets).toStrictEqual([]);
});
