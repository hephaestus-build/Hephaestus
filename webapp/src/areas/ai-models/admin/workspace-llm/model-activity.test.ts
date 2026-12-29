import { expect, it } from "vitest";
import type { AvailableLlmModel, RecentModelUsage } from "@/api/types.gen";
import { modelActivity, estimateCost, usageFor } from "./model-activity";

const model: AvailableLlmModel = {
	scope: "SHARED",
	id: 2,
	pricingMode: "PRICED",
	displayName: "Atlas",
	connectionDisplayName: "Service",
	dataHandlingTier: "CLOUD",
	per1mInputUsd: 2,
	per1mOutputUsd: 10,
	per1mCacheReadUsd: 0.1,
};
const row: RecentModelUsage = {
	scope: "SHARED",
	modelId: 2,
	day: new Date("2026-02-01"),
	operation: "REVIEW",
	calls: 3,
	failures: 1,
	costUsd: 1.75,
	incompleteCost: false,
	inputTokens: 250_000,
	outputTokens: 100_000,
	cacheReadTokens: 500_000,
	cacheWriteTokens: 1,
	timedCalls: 3,
	meanSeconds: 2,
};
it("weights the mean by measured calls and keeps both catalogs separate", () => {
	expect(
		usageFor(model, [
			row,
			{ ...row, scope: "WORKSPACE" },
			{ ...row, calls: 1, timedCalls: 1, meanSeconds: 6, operation: "TEST" },
		]),
	).toMatchObject({
		calls: 4,
		time: "3 s",
		spend: "$3.50",
		purposes: [
			{ name: "Reviews", count: 3 },
			{ name: "Tests", count: 1 },
		],
	});
});
it("withholds the estimate when cache writes have no price", () => {
	expect(estimateCost(modelActivity([row]), model)).toBeUndefined();
	expect(estimateCost(modelActivity([{ ...row, cacheWriteTokens: 0 }]), model)).toBe(1.55);
});
