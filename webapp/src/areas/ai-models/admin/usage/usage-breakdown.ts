import type { PeriodModelUsage, PeriodUsage, WorkspaceRunDay } from "@/api/types.gen";
import { resourcePurpose, groupsOf } from "@/areas/reviews/admin/overview/resource-groups";
import { byDate, runTimeline } from "@/areas/reviews/admin/overview/review-timeline";
import {
	reviewRangeStart,
	UTC_DAY_MS,
	type ReviewRange,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { durationText } from "@/lib/dates";
import { itemKindLabel } from "@/lib/item-kinds";
import { formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";

export function usageWindows(month: string, range: ReviewRange | undefined, now: number) {
	if (range === "all") {
		return { current: { allTime: true } };
	}
	const from = range ? reviewRangeStart(now, range) : new Date(`${month}-01T00:00:00Z`);
	const next = new Date(from);
	next.setUTCMonth(next.getUTCMonth() + 1);
	const end = reviewRangeStart(now, "today").getTime() + UTC_DAY_MS;
	const until = range ? end : Math.min(end, next.getTime());
	return {
		current: { from, to: until === end ? undefined : new Date(until) },
		previous: { from: new Date(2 * from.getTime() - until), to: from },
	};
}

export const dimensions = ["Purpose", "Model", "Practice", "Kind of work"] as const;
export type Dimension = (typeof dimensions)[number];
export const units = [
	"AI spend",
	"Tokens",
	"New input",
	"Cache reads",
	"Cache writes",
	"Output",
	"Reasoning within output",
	"Run time",
] as const;
export type Unit = (typeof units)[number];

const micros = (usd: number) => Math.round(usd * 1_000_000);
export const dollars = (value: number) => formatCostUsd(value / 1_000_000);
export function formatUnit(unit: Unit, amount: number) {
	if (unit === "AI spend") {
		return dollars(amount);
	}
	if (unit === "Run time") {
		return durationText(amount / 1000);
	}
	return formatNumber(amount);
}
export function cacheShare(rows: PeriodModelUsage[]) {
	let reads = 0;
	let input = 0;
	for (const row of rows) {
		reads += row.cacheReadTokens;
		input += row.inputTokens + row.cacheReadTokens + row.cacheWriteTokens;
	}
	return input > 0 ? (100 * reads) / input : null;
}
function amountFor(row: PeriodModelUsage, unit: Unit) {
	if (row.unmeasured > 0) {
		if (unit === "AI spend" && row.confirmedUsd === 0) {
			return null;
		}
		if (
			unit !== "AI spend" &&
			row.inputTokens + row.cacheReadTokens + row.cacheWriteTokens + row.outputTokens === 0
		) {
			return null;
		}
	}
	switch (unit) {
		case "AI spend": {
			return micros(row.confirmedUsd);
		}
		case "New input": {
			return row.inputTokens;
		}
		case "Cache reads": {
			return row.cacheReadTokens;
		}
		case "Cache writes": {
			return row.cacheWriteTokens;
		}
		case "Output": {
			return row.outputTokens;
		}
		case "Reasoning within output": {
			return row.reasoningTokens;
		}
		case "Tokens": {
			return row.inputTokens + row.cacheReadTokens + row.cacheWriteTokens + row.outputTokens;
		}
		case "Run time": {
			return 0;
		}
	}
}
function nameFor(row: PeriodModelUsage, dimension: Dimension) {
	switch (dimension) {
		case "Purpose": {
			return resourcePurpose(row.operation);
		}
		case "Model": {
			return row.model ?? "Unknown model";
		}
		case "Practice": {
			return row.practice ?? "No single practice";
		}
		case "Kind of work": {
			return row.itemKind == null ? "Other or unlinked work" : itemKindLabel(row.itemKind, 2);
		}
	}
}
export interface ReviewCharge {
	id: string;
	cost: number;
	incomplete: boolean;
}
function reviews(rows: PeriodModelUsage[]) {
	const charges = new Map<string, ReviewCharge>();
	for (const row of rows) {
		if (row.reviewId == null) {
			continue;
		}
		const charge = charges.get(row.reviewId) ?? { id: row.reviewId, cost: 0, incomplete: false };
		charge.cost += micros(row.confirmedUsd);
		charge.incomplete ||= row.unmeasured > 0;
		charges.set(row.reviewId, charge);
	}
	return [...charges.values()].sort((a, b) => b.cost - a.cost);
}

export interface UsagePeriod {
	usage: PeriodUsage;
	days?: WorkspaceRunDay[];
}
export function breakdown({ usage, days }: UsagePeriod, unit: Unit, dimension: Dimension) {
	// Retention can start mid-day. The ledger timestamps its first bucket at UTC midnight.
	const from = new Date(usage.from);
	if (unit === "Run time") {
		for (const run of days ?? []) {
			if (run.day < from) {
				from.setTime(run.day.getTime());
			}
		}
	}
	from.setUTCHours(0, 0, 0, 0);
	const timeline = runTimeline(undefined, undefined, usage, { from, to: usage.to });
	const rows =
		unit === "Run time"
			? (days ?? []).map((row) => ({
					day: row.day,
					name: resourcePurpose(row.operation),
					value: row.elapsed == null ? null : Math.round(row.elapsed * 1000),
					incomplete: false,
				}))
			: usage.models.map((row) => ({
					day: row.day,
					name: nameFor(row, dimension),
					value: amountFor(row, unit),
					incomplete: unit === "AI spend" && row.unmeasured > 0,
				}));
	const sum = (items: typeof rows) => items.reduce((acc, row) => acc + (row.value ?? 0), 0);
	const grouped = groupsOf(usage.models, (row) => nameFor(row, dimension));
	const parts = Array.from(
		groupsOf(rows, (row) => row.name),
		([name, items]) => {
			const calls = grouped.get(name) ?? [];
			const charges = reviews(calls);
			return {
				name,
				value: sum(items),
				measured: items.some((item) => item.value != null),
				charges,
				average:
					charges.length === 0 || charges.some((r) => r.incomplete)
						? undefined
						: charges.reduce((n, r) => n + r.cost, 0) / charges.length,
				incomplete: items.some((item) => item.incomplete || item.value === null),
			};
		},
	).sort((a, b) => b.value - a.value);
	const colors = [
		"var(--color-foreground)",
		"var(--color-muted-foreground)",
		"color-mix(in oklab,var(--color-foreground) 34%,var(--color-background))",
		"color-mix(in oklab,var(--color-foreground) 20%,var(--color-background))",
	];
	const buckets = timeline
		? byDate(timeline, rows, (items) => {
				if (
					(items.length === 0 && usage.partialHistory && unit !== "Run time") ||
					items.some((row) => row.incomplete) ||
					(items.length > 0 && items.every((row) => row.value == null))
				) {
					return { count: null };
				}
				const named = groupsOf(items, (row) => row.name);
				const segments = parts.slice(0, 4).map(({ name }, index) => ({
					key: name,
					count: sum(named.get(name) ?? []),
					fill: colors[index],
				}));
				const rest = sum(items) - segments.reduce((n, r) => n + r.count, 0);
				if (rest > 0) {
					segments.push({ key: "Remaining", count: rest, fill: "var(--color-border)" });
				}
				const summary = segments
					.filter((r) => r.count > 0)
					.map((r) => `${r.key} ${formatUnit(unit, r.count)}`)
					.join(", ");
				return { count: sum(items), segments, summary, detail: summary };
			})
		: [];
	const cache = timeline
		? byDate(timeline, usage.models, (items) => ({ count: cacheShare(items) }))
		: [];
	return {
		timeline,
		parts,
		buckets,
		colors,
		cache,
		total:
			unit === "AI spend"
				? usage.totals.reduce((n, row) => n + micros(row.confirmedUsd), 0)
				: sum(rows),
		allReviews: reviews(usage.models),
		failed: usage.models.reduce((n, row) => n + micros(row.failedUsd ?? 0), 0),
		cancelled: usage.models.reduce((n, row) => n + micros(row.cancelledUsd ?? 0), 0),
	};
}
