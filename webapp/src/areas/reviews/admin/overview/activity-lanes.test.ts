import { expect, it } from "vitest";

import { overviewPeriod, scopeOf } from "@/stories/linked-overview-fixtures";
import { activityLanes } from "./activity-lanes";

it("gives each part of a stack a distinct key, including mentoring runs that never started", () => {
	const period = overviewPeriod("normal", "30d");
	const day = period.overview.from;
	period.activity.days = [
		{ day, operation: "TURN", state: "ENDED", outcome: "DEADLINE", amount: 2, retried: 0 },
		{ day, operation: "TURN", state: "ENDED", outcome: "NOT_STARTED", amount: 1, retried: 0 },
		{ day, operation: "TURN", state: "LEASED", amount: 1, retried: 0 },
		{ day, operation: "TURN", state: "QUEUED", amount: 3, retried: 0 },
	];
	const lanes = activityLanes({
		workspaceSlug: "orbit",
		period,
		previousName: "the previous 30 days",
		scope: scopeOf(period),
		few: false,
	});
	const mentoring = lanes.find(({ key }) => key === "mentoring")?.bars[0];
	expect(mentoring?.count).toBe(7);
	expect(mentoring?.segments).toContainEqual(
		expect.objectContaining({ key: "DEADLINE", count: 2 }),
	);
	expect(mentoring?.segments).toContainEqual(
		expect.objectContaining({ key: "NOT_STARTED", count: 1 }),
	);
	const stacks = lanes.map(({ bars }) => bars[0]?.segments).filter((parts) => parts !== undefined);
	expect(stacks.length).toBeGreaterThanOrEqual(4);
	for (const parts of stacks) {
		expect(new Set(parts.map(({ tone }) => tone)).size).toBe(parts.length);
	}
});
