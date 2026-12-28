import { expect, it } from "vitest";

import type { ReviewUsageAttempt } from "@/api/types.gen";

import {
	attemptCostText,
	attemptUsageText,
	costText,
	inputFromCacheText,
	reviewCacheUsage,
} from "./review-usage";

it("weights attempts by all input tokens, including cache writes", () => {
	expect(
		reviewCacheUsage([
			{ inputTokens: 100, cacheReadTokens: 900, cacheWriteTokens: 0 },
			{ inputTokens: 1000, cacheReadTokens: 0, cacheWriteTokens: 1000 },
		]),
	).toStrictEqual({ read: 900, written: 1000, input: 3000, readShare: 0.3 });
});

it("separates no recorded input from recorded input with no reported cache reads", () => {
	expect(reviewCacheUsage([]).readShare).toBeUndefined();
	expect(
		reviewCacheUsage([{ inputTokens: 0, cacheReadTokens: 0, cacheWriteTokens: 0 }]).readShare,
	).toBeUndefined();
	expect(
		reviewCacheUsage([{ inputTokens: 100, cacheReadTokens: 0, cacheWriteTokens: 0 }]).readShare,
	).toBe(0);
	expect(
		reviewCacheUsage([{ inputTokens: 0, cacheReadTokens: 100, cacheWriteTokens: 0 }]).readShare,
	).toBe(1);
});

it.each([
	["no attempt", [], "No usage recorded"],
	["no cache read or write", [[24_000, 0, 0]], "None reported"],
	["a tiny read, never as 0%", [[24_000, 1, 0]], "Under 0.1% of 24,001 tokens"],
	[
		"reads of several attempts",
		[
			[11_000, 0, 0],
			[13_000, 2000, 0],
		],
		"7.7% of 26,000 tokens",
	],
	["writes with no read", [[1000, 0, 1000]], "0% of 2,000 tokens"],
] as const)("says the input from cache for %s", (_, attempts, sentence) => {
	const usage = reviewCacheUsage(
		attempts.map(([inputTokens, cacheReadTokens, cacheWriteTokens]) => ({
			inputTokens,
			cacheReadTokens,
			cacheWriteTokens,
		})),
	);

	expect(inputFromCacheText(usage)).toBe(sentence);
});

const attempt = (fields: Partial<ReviewUsageAttempt> = {}): ReviewUsageAttempt => ({
	attempt: 0,
	jobId: "11111111-1111-1111-1111-111111111000",
	pricingState: "PRICED",
	includesUpperBound: false,
	costUsd: "0.03",
	calls: 4,
	inputTokens: 13_000,
	outputTokens: 614,
	reasoningTokens: 80,
	cacheReadTokens: 0,
	cacheWriteTokens: 0,
	...fields,
});

const unpriced = attempt({ pricingState: "UNPRICED", costUsd: null });

it.each([
	["no attempt", [], {}, "No usage recorded"],
	["one attempt", [attempt()], {}, "$0.04"],
	["several attempts", [attempt(), attempt()], {}, "$0.04 over 2 attempts"],
	[
		"a call that was not measured, as a ceiling",
		[attempt(), attempt()],
		{ includesUpperBound: true },
		"Up to $0.04 over 2 attempts",
	],
	[
		"one attempt with no price, never as zero",
		[attempt(), unpriced],
		{ priced: false, costUsd: null },
		"Not known: 1 attempt has no price",
	],
	[
		"attempts with no price",
		[unpriced, unpriced],
		{ priced: false, costUsd: null },
		"Not known: 2 attempts have no price",
	],
] as const)("says the cost of %s", (_, attempts, fields, sentence) => {
	expect(
		costText(
			{ costUsd: "0.0425", priced: true, includesUpperBound: false, ...fields },
			{ calls: 0, inputTokens: 0, outputTokens: 0, attempts: [...attempts] },
		),
	).toBe(sentence);
});

it.each([
	["a priced one", {}, "$0.04"],
	["one with a call that was not measured", { includesUpperBound: true }, "Up to $0.04"],
	[
		"one with a call without a price",
		{ priced: false, costUsd: null },
		"Not known: some usage has no price",
	],
] as const)("names no attempts in the cost of a personal review: %s", (_, fields, sentence) => {
	expect(
		costText({ costUsd: "0.0425", priced: true, includesUpperBound: false, ...fields }, null),
	).toBe(sentence);
});

it.each([
	[attempt(), "$0.03"],
	[attempt({ includesUpperBound: true }), "up to $0.03, usage of some calls not measured"],
	[unpriced, "no price known"],
	[attempt({ pricingState: "NO_CHARGE", costUsd: "0" }), "no charge"],
])("says the cost of one attempt", (one, sentence) => {
	expect(attemptCostText(one)).toBe(sentence);
});

it.each([
	[attempt(), "13,000 tokens read · 614 written · 4 calls"],
	[attempt({ calls: 1, cacheReadTokens: 2000 }), "13,000 tokens read · 614 written · 1 call"],
])("says the tokens and calls of one attempt", (one, sentence) => {
	expect(attemptUsageText(one)).toBe(sentence);
});
