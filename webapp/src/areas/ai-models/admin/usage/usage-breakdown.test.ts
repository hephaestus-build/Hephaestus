import { describe, expect, it } from "vitest";
import type { PeriodModelUsage } from "@/api/types.gen";
import { breakdown, cacheShare, dimensions, usageWindows } from "./usage-breakdown";

const from = new Date("2026-05-01T00:00:00Z");
const to = new Date("2026-05-04T00:00:00Z");
const review: PeriodModelUsage = {
	day: from,
	operation: "REVIEW",
	funding: "INSTANCE",
	model: "A",
	reviewId: "first",
	practice: "Tests",
	itemKind: "scm.issue",
	confirmedUsd: 0.11,
	failedUsd: 0.08,
	unmeasured: 0,
	inputTokens: 300,
	cacheReadTokens: 600,
	cacheWriteTokens: 100,
	outputTokens: 75,
	reasoningTokens: 55,
};
const models = [
	review,
	{ ...review, model: "B", failedUsd: 0, confirmedUsd: 0.17, cancelledUsd: 0.1 },
	{
		...review,
		day: new Date("2026-05-03T00:00:00Z"),
		operation: "CALIBRATION",
		model: undefined,
		practice: undefined,
		itemKind: undefined,
		reviewId: undefined,
		failedUsd: 0,
		confirmedUsd: 0.01,
	},
];
const usage = {
	from,
	to,
	models,
	totals: [{ funding: "INSTANCE", confirmedUsd: 0.29, unmeasured: 0 }],
	partialHistory: false,
};

describe("Resources", () => {
	it.each(dimensions)("keeps every charge when grouped by %s", (dimension) => {
		const data = breakdown({ usage }, "AI spend", dimension);
		expect(data.parts.reduce((n, row) => n + row.value, 0)).toBe(data.total);
		expect(data.buckets.map((row) => row.count)).toStrictEqual([280_000, 0, 10_000]);
		expect(data.allReviews).toStrictEqual([{ id: "first", cost: 280_000, incomplete: false }]);
		expect(data.failed).toBe(80_000);
		expect(data.cancelled).toBe(100_000);
	});
	it("counts reasoning once and compares cache reads against all input", () => {
		expect(breakdown({ usage }, "Tokens", "Purpose").total).toBe(3225);
		expect(breakdown({ usage }, "Reasoning within output", "Model").total).toBe(165);
		expect(cacheShare(models)).toBe(60);
		expect(cacheShare([])).toBeNull();
	});
	it("keeps unavailable measurements distinct from zero", () => {
		const data = breakdown(
			{
				usage: {
					...usage,
					from: new Date("2026-05-01T12:30:00Z"),
					partialHistory: true,
					models: [{ ...review, unmeasured: 1 }],
				},
			},
			"AI spend",
			"Purpose",
		);
		expect(data.buckets[0]?.count).toBeNull();
		expect(data.parts[0]?.value).toBe(110_000);
		expect(data.buckets[1]?.count).toBeNull();
		expect(data.parts[0]?.average).toBeUndefined();
		expect(data.allReviews[0]?.incomplete).toBe(true);
		const time = breakdown(
			{ usage, days: [{ day: from, amount: 2, operation: "REVIEW", state: "ENDED", retried: 0 }] },
			"Run time",
			"Purpose",
		);
		expect(time.parts[0]?.measured).toBe(false);
		expect(time.buckets[0]?.count).toBeNull();
	});
	it("starts the chart with the first retained run, even before the first usage event", () => {
		const earlier = new Date("2026-04-30T00:00:00Z");
		const data = breakdown(
			{
				usage,
				days: [
					{ day: earlier, amount: 1, operation: "REVIEW", state: "ENDED", retried: 0, elapsed: 20 },
				],
			},
			"Run time",
			"Purpose",
		);
		expect(data.buckets[0]?.count).toBe(20_000);
		expect(data.total).toBe(20_000);
	});
	it("shows a gap for missing token counts but keeps measured zeroes", () => {
		const missing = {
			...review,
			unmeasured: 1,
			inputTokens: 0,
			cacheReadTokens: 0,
			cacheWriteTokens: 0,
			outputTokens: 0,
			reasoningTokens: 0,
		};
		const data = breakdown(
			{
				usage: {
					...usage,
					models: [
						missing,
						{ ...missing, day: new Date("2026-05-02T00:00:00Z"), unmeasured: 0, model: "B" },
					],
				},
			},
			"Tokens",
			"Model",
		);
		expect(data.buckets.map((row) => row.count)).toStrictEqual([null, 0, 0]);
		expect(data.parts.find((part) => part.name === "A")?.measured).toBe(false);
	});
	it("uses the same UTC days as Overview and a disjoint previous period", () => {
		const now = Date.parse("2026-05-30T23:59:59Z");
		expect(usageWindows("2026-05", "30d", now)).toStrictEqual({
			current: { from, to: undefined },
			previous: { from: new Date("2026-04-01T00:00:00Z"), to: from },
		});
		expect(usageWindows("2026-04", undefined, now).current).toStrictEqual({
			from: new Date("2026-04-01T00:00:00Z"),
			to: from,
		});
		expect(usageWindows("2026-05", "all", now)).toStrictEqual({ current: { allTime: true } });
	});
});
