import type { AvailableLlmModel, RecentModelUsage } from "@/api/types.gen";
import { groupsOf, resourcePurpose } from "@/areas/reviews/admin/overview/resource-groups";
import { formatCostUsd } from "@/lib/money";

export function modelActivity(rows: RecentModelUsage[]) {
	const sum = (value: (row: RecentModelUsage) => number) =>
		rows.reduce((n, row) => n + value(row), 0);
	const timed = sum((row) => row.timedCalls);
	const mean = timed > 0 ? sum((row) => (row.meanSeconds ?? 0) * row.timedCalls) / timed : null;
	const cost = sum((row) => Math.round(row.costUsd * 1_000_000)) / 1_000_000;
	const partial = rows.some((row) => row.incompleteCost);
	return {
		calls: sum((row) => row.calls),
		failures: sum((row) => row.failures),
		time: mean === null ? "—" : `${mean.toLocaleString("en-US", { maximumFractionDigits: 2 })} s`,
		spend:
			partial && cost === 0 ? "Unavailable" : (partial ? "At least " : "") + formatCostUsd(cost),
		purposes: Array.from(
			groupsOf(rows, (row) =>
				row.operation === "TEST" ? "Tests" : resourcePurpose(row.operation),
			),
			([name, items]) => ({ name, count: items.reduce((n, item) => n + item.calls, 0) }),
		),
		input: sum((row) => row.inputTokens),
		output: sum((row) => row.outputTokens),
		reads: sum((row) => row.cacheReadTokens),
		writes: sum((row) => row.cacheWriteTokens),
	};
}

export function usageFor(model: AvailableLlmModel, rows: RecentModelUsage[]) {
	const matches = rows.filter((row) => row.scope === model.scope && row.modelId === model.id);
	return matches.length > 0 ? modelActivity(matches) : undefined;
}

/** Apply the proposed rates to the same token mix. A missing rate matters only if those tokens were used. */
export function estimateCost(usage: ReturnType<typeof modelActivity>, model: AvailableLlmModel) {
	if (model.pricingMode === "NO_CHARGE") {
		return 0;
	}
	if (model.pricingMode !== "PRICED") {
		return;
	}
	const charges = [
		{ count: usage.input, rate: model.per1mInputUsd },
		{ count: usage.output, rate: model.per1mOutputUsd },
		{ count: usage.reads, rate: model.per1mCacheReadUsd },
		{ count: usage.writes, rate: model.per1mCacheWriteUsd },
	];
	let total = 0;
	for (const { count, rate } of charges) {
		if (count === 0) {
			continue;
		}
		if (rate == null) {
			return;
		}
		total += count * rate;
	}
	return total / 1_000_000;
}
