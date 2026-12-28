import { fn, expect } from "storybook/test";
import preview from "#.storybook/preview";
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
/** Open the model breakdown to inspect input and output tokens. */
export const Measured = meta.story({
	args: {
		activity: {
			asOf: practiceReviewTiming.to,
			turns: 0,
			knownParticipants: 0,
			calibration: [],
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
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("meter", { name: "Reviews share of measured spend" }),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Models and tokens" }));
		await expect(await canvas.findByText(/GPT-4o mini/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Timing and retries" }));
		await expect(await canvas.findByText(/1 retried/u)).toBeVisible();
		await expect(canvas.getByText("Average time to finish, including wait 3 min")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Timing and retries" }));
		await expect(canvas.getByRole("button", { name: "Timing and retries" })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
	},
});
export const TwoPayers = meta.story({
	args: {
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
export const Loading = meta.story({
	args: { usage: { status: "loading" }, timing: { status: "loading" } },
});
export const Unavailable = meta.story({
	args: {
		usage: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
});

const week = activityPeriod("busy", "7d");
/** The two charts share the same days. A charge belongs to its call date, time belongs to the run start. */
export const Trends = meta.story({
	args: {
		timeline: week.overview,
		activity: week.activity,
		usage: { status: "ready", usage: week.usage },
		timing: { status: "ready", timing: week.timing, stale: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("slider", { name: "Date for ai spend" })).toHaveValue("6");
		await expect(canvas.getByRole("slider", { name: "Date for run time" })).toHaveValue("6");
		await expect(canvas.getByText("Median review wait 3 s")).toBeVisible();
	},
});
