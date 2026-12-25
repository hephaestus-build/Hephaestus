import type { ReviewUsage, ReviewUsageAttempt } from "@/api/types.gen";
import { formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";

/** Input, cache reads and cache writes are disjoint buckets in the usage ledger. */
export function reviewCacheUsage(
	attempts: readonly Pick<
		ReviewUsageAttempt,
		"inputTokens" | "cacheReadTokens" | "cacheWriteTokens"
	>[],
) {
	let read = 0;
	let written = 0;
	let input = 0;
	for (const attempt of attempts) {
		read += attempt.cacheReadTokens;
		written += attempt.cacheWriteTokens;
		input += attempt.inputTokens + attempt.cacheReadTokens + attempt.cacheWriteTokens;
	}
	return { read, written, input, readShare: input === 0 ? undefined : read / input };
}

const cachePercent = new Intl.NumberFormat("en-US", {
	style: "percent",
	maximumFractionDigits: 1,
});

export function inputFromCacheText({
	read,
	written,
	input,
	readShare,
}: ReturnType<typeof reviewCacheUsage>): string {
	if (readShare === undefined) {
		return "No usage recorded";
	}
	if (read === 0 && written === 0) {
		return "None reported";
	}
	const percentage =
		readShare > 0 && readShare < 0.001 ? "Under 0.1%" : cachePercent.format(readShare);
	return `${percentage} of ${formatNumber(input)} tokens`;
}

export function costText(usage: ReviewUsage): string {
	const { attempts, costUsd, priced } = usage;
	if (attempts.length === 0) {
		return "No usage recorded";
	}
	if (priced && costUsd !== null) {
		// A cost that counts an unmeasured call's upper bound is a ceiling, never an exact cost.
		const cost = `${usage.includesUpperBound ? "Up to " : ""}${formatCostUsd(Number(costUsd))}`;
		return attempts.length > 1 ? `${cost} over ${attempts.length} attempts` : cost;
	}
	const unpriced = attempts.filter((attempt) => attempt.pricingState === "UNPRICED").length;
	return unpriced === 1
		? "Not known: 1 attempt has no price"
		: `Not known: ${unpriced} attempts have no price`;
}

export function attemptCostText(attempt: ReviewUsageAttempt): string {
	if (attempt.pricingState === "NO_CHARGE") {
		return "no charge";
	}
	if (attempt.costUsd === null) {
		return "no price known";
	}
	const cost = formatCostUsd(Number(attempt.costUsd));
	return attempt.includesUpperBound ? `up to ${cost}, usage of some calls not measured` : cost;
}

/** Tokens read leave out cache reads and cache writes, like the total "Tokens read" of the review. */
export function attemptUsageText({
	calls,
	inputTokens,
	outputTokens,
}: Pick<ReviewUsageAttempt, "calls" | "inputTokens" | "outputTokens">): string {
	const callsText = calls === 1 ? "1 call" : `${formatNumber(calls)} calls`;
	return `${formatNumber(inputTokens)} tokens read · ${formatNumber(outputTokens)} written · ${callsText}`;
}
