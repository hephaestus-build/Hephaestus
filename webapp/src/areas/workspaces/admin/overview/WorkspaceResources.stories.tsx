import { fn, expect } from "storybook/test";
import preview from "#.storybook/preview";
import { usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import { practiceReviewTiming } from "@/areas/reviews/admin/practice-reviews/fixtures";
import { withStandardPage } from "@/stories/decorators";
import { activityPeriod } from "./overview-activity-fixtures";
import { WorkspaceResources } from "./WorkspaceResources";

const model = {
	day: practiceReviewTiming.from,
	operation: "REVIEW",
	model: "GPT-4o mini",
	funding: "INSTANCE",
	confirmedUsd: 17.43,
	unmeasured: 0,
	inputTokens: 110_200,
	cacheReadTokens: 50_100,
	cacheWriteTokens: 10_500,
	reasoningTokens: 4000,
	outputTokens: 19_200,
};
const usage = {
	from: practiceReviewTiming.from,
	to: practiceReviewTiming.to,
	partialHistory: false,
	models: [model],
	totals: [model],
};
const meta = preview.meta({
	component: WorkspaceResources,
	decorators: [withStandardPage],
	args: {
		timing: { status: "ready", timing: practiceReviewTiming, stale: false },
		usage: { status: "ready", usage },
	},
});
/** Cache reads and writes count once. Reasoning is part of output. */
export const Measured = meta.story({
	args: {
		activity: {
			asOf: practiceReviewTiming.to,
			turns: 0,
			knownParticipants: 0,
			testDays: [],
			active: [],
			days: [
				{
					day: model.day,
					operation: "REVIEW",
					state: "ENDED",
					outcome: "COMPLETED",
					amount: 6,
					retried: 1,
					waiting: 48,
					elapsed: 1200,
					completionSeconds: 1248,
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("meter", { name: "Reviews share of measured spend" }),
		).toBeVisible();
		await expect(canvas.getByText("GPT-4o mini")).toBeVisible();
		await expect(canvas.getByText("Time to first comment")).toBeVisible();
		await expect(canvas.getByText((190_000).toLocaleString())).toBeVisible();
		await expect(canvas.getByText("Reasoning within output")).toBeVisible();
	},
});
const monthly = {
	status: "ready" as const,
	report: {
		...usageReport(),
		ownProviderInUse: true,
		ownProviderBudgetChoice: "LIMIT" as const,
		ownProviderTotalCostUsd: 8.88,
		ownProviderMonthlyBudgetUsd: 20,
	},
};
export const TwoPayers = meta.story({
	args: {
		budget: monthly,
		usage: {
			status: "ready",
			usage: {
				...usage,
				totals: [model, { funding: "WORKSPACE", confirmedUsd: 0, unmeasured: 1 }],
				models: [model, { ...model, funding: "WORKSPACE", confirmedUsd: 0, unmeasured: 1 }],
			},
		},
	},
});
export const Empty = meta.story({
	args: {
		usage: { status: "ready", usage: { ...usage, models: [], totals: [] } },
		timing: { status: "ready", stale: false, timing: activityPeriod("new", "30d").timing },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No usage recorded.")).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Run time" })).toBeNull();
	},
});
/** Review timing can still be available when individual run measurements have expired. */
export const CommentTimeOnly = meta.story({
	args: { usage: { status: "ready", usage: { ...usage, models: [], totals: [] } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Time to first comment")).toBeVisible();
		await expect(canvas.queryByRole("list", { name: "run time" })).toBeNull();
	},
});
export const Loading = meta.story({
	args: { usage: { status: "loading" }, timing: { status: "loading" } },
});
export const Unavailable = meta.story({
	args: {
		usage: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
});

const week = activityPeriod("busy", "7d");
/** The charts share the same days. A charge belongs to its call date, time belongs to the run start. */
export const Trends = meta.story({
	args: {
		timeline: week.overview,
		budget: monthly,
		activity: week.activity,
		usage: { status: "ready", usage: week.usage },
		timing: { status: "ready", timing: week.timing, stale: false },
	},
	play: async ({ canvas }) => {
		const tokens = canvas.getByRole("slider", { name: "Date for tokens" });
		await expect(tokens).toHaveValue("6");
		tokens.focus();
		await expect(
			await canvas.findByText(/New input .*Cache reads .*Cache writes .*Output/u),
		).toBeVisible();
		tokens.blur();
		await expect(canvas.getByRole("slider", { name: "Date for ai spend" })).toHaveValue("6");
		await expect(canvas.getByRole("slider", { name: "Date for run time" })).toHaveValue("6");
		await expect(canvas.getByText("Time to first comment")).toBeVisible();
	},
});
