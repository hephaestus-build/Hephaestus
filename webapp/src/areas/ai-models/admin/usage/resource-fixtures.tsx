import { fn } from "storybook/test";
import type { PeriodModelUsage, WorkspaceLlmUsageReport } from "@/api/types.gen";
import { groupsOf } from "@/areas/reviews/admin/overview/resource-groups";
import { STORY_NOW } from "@/stories/story-clock";
import { STORY_MONTH, usageReport } from "./fixtures";
import type { UsagePeriod } from "./usage-breakdown";
import { ReviewCosts, type UsageExplorerProps } from "./UsageExplorer";

const titles = [
	"Keep the selected branch after a refresh",
	"Load the course list in batches",
	"Handle a cancelled upload",
	"Restore keyboard focus after saving",
	"Skip archived repositories",
];
const names = new Map<string, string>();
const now = new Date(STORY_NOW);
function period(offset: number): UsagePeriod {
	const to = new Date(
		Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() + 1 - offset),
	);
	const from = new Date(to.getTime() - 30 * 86_400_000);
	const models: PeriodModelUsage[] = [];
	for (let index = 0; index < 30; index += 1) {
		const day = new Date(from.getTime() + index * 86_400_000);
		if (index === 4 || index === 13) {
			continue;
		}
		for (const operation of ["REVIEW", "MENTORING", "CALIBRATION"]) {
			const review = operation === "REVIEW";
			const mentoring = operation === "MENTORING";
			if (!review && !mentoring && index % 3 !== 0) {
				continue;
			}
			const base = ((index * 13 + 1) % 17) + 1;
			const multiplier = offset === 0 ? 9 : 6;
			const otherCost = mentoring ? 12 + (index % 4) * 6 : base * 3;
			const cents = review ? base * multiplier : otherCost;
			const practice = index % 2 === 0 ? "Tests for changed behavior" : "Small changes";
			const itemKind = index % 3 === 0 ? "scm.issue" : "scm.pull_request";
			const reviewId = review
				? `00000000-0000-4000-8000-${String(index).padStart(12, "0")}`
				: undefined;
			if (reviewId != null) {
				names.set(reviewId, `${titles[index % titles.length] ?? "Review"} (#${189 + index})`);
			}
			models.push({
				day,
				operation,
				funding: mentoring ? "WORKSPACE" : "INSTANCE",
				model: mentoring ? "GPT-4o mini" : "Claude Sonnet",
				practice: review ? practice : undefined,
				itemKind: review ? itemKind : undefined,
				reviewId,
				failedUsd: review && index === 9 ? cents / 100 : 0,
				cancelledUsd: review && index === 22 ? cents / 100 : 0,
				confirmedUsd: cents / 100,
				unmeasured: 0,
				inputTokens: 2100 * cents,
				cacheReadTokens: base * 480 * cents,
				cacheWriteTokens: 180 * cents,
				outputTokens: 320 * cents,
				reasoningTokens: 80 * cents,
			});
		}
	}
	const totals = Array.from(
		groupsOf(models, (row) => row.funding),
		([funding, rows]) => ({ funding, confirmedUsd: cost(rows), unmeasured: 0 }),
	);
	return {
		usage: { from, to, models, totals, partialHistory: false },
		days: models.map(({ day, operation, confirmedUsd }) => ({
			day,
			operation,
			amount: 1,
			state: "ENDED",
			retried: 0,
			elapsed: Math.round(confirmedUsd * 80),
		})),
	};
}
function cost(rows: PeriodModelUsage[]) {
	return rows.reduce((n, row) => n + Math.round(row.confirmedUsd * 100), 0) / 100;
}
const current = period(0);
export const resources = {
	range: "30d",
	onRangeChange: fn(),
	state: { status: "ready", ...current },
	previous: period(30),
	reviewList: (rows) => <ReviewCosts workspaceSlug="acme" charges={rows} titles={names} />,
} satisfies Omit<UsageExplorerProps, "month">;
const rows = current.usage.models.filter((row) => row.day.toISOString().startsWith(STORY_MONTH));
function spend(items: PeriodModelUsage[]) {
	return {
		instanceTotalCostUsd: cost(items.filter((row) => row.funding === "INSTANCE")),
		ownProviderTotalCostUsd: cost(items.filter((row) => row.funding === "WORKSPACE")),
		events: items.length,
		unpricedEventCount: 0,
	};
}
const jobTypes = new Map([
	["REVIEW", "PRACTICE_REVIEW"],
	["MENTORING", "CONVERSATION_TURN"],
]);
export const resourceReport: WorkspaceLlmUsageReport = {
	...usageReport(),
	...spend(rows),
	instanceMonthlyBudgetUsd: 32,
	ownProviderInUse: true,
	ownProviderMonthlyBudgetUsd: 10,
	ownProviderBudgetChoice: "LIMIT",
	byJobType: Array.from(
		groupsOf(rows, (row) => row.operation),
		([type, items]) => ({
			...spend(items),
			jobType: jobTypes.get(type) ?? type,
			inputTokens: items.reduce((n, row) => n + row.inputTokens, 0),
			cacheReadTokens: items.reduce((n, row) => n + row.cacheReadTokens, 0),
			cacheWriteTokens: items.reduce((n, row) => n + row.cacheWriteTokens, 0),
			outputTokens: items.reduce((n, row) => n + row.outputTokens, 0),
			reasoningTokens: items.reduce((n, row) => n + row.reasoningTokens, 0),
			totalCalls: items.length,
		}),
	),
	byDay: Array.from(
		groupsOf(rows, (row) => row.day),
		([day, items]) => ({ day, ...spend(items) }),
	),
};
