import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import {
	agentCall,
	failedCall,
	workflowCall,
} from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";
import { reviewSteps } from "@/areas/reviews/admin/practice-reviews/review-step-fixtures";
import { minutesBefore } from "@/stories/story-clock";
import { ReviewBreakdown } from "./ReviewBreakdown";

const usage = {
	practiceSlugs: ["retry"],
	inputTokens: 640,
	cachedTokens: 320,
	outputTokens: 170,
	cost: { priced: true, costUsd: "0.06", includesUpperBound: false },
};
const calls = [
	workflowCall,
	{ ...agentCall, ...usage, attempt: 1 },
	{ ...failedCall, ...usage, attempt: 0 },
	{ ...agentCall, ...usage, id: "linked", attempt: 0, practiceSlugs: ["retry", "verify"] },
];
const meta = preview.meta({
	component: ReviewBreakdown,
	args: {
		calls,
		now: minutesBefore(1).getTime(),
		practiceNames: { retry: "Test the retry", verify: "Describe the checks" },
		onSelect: fn(),
	},
});
export const SharedCall = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const row = within(canvas.getByRole("row", { name: /^Test the retry 2 1 2/u }));
		await expect(row.getByText("1,280")).toBeVisible();
		await expect(row.getByText("340")).toBeVisible();
		await expect(
			canvas.getByRole("row", { name: /^Test the retry, Describe the checks 1/u }),
		).toBeVisible();
		await userEvent.click(row.getByRole("button", { name: "Test the retry" }));
		await expect(args.onSelect).toHaveBeenCalledWith(failedCall.id);
	},
});
export const SmallCost = meta.story({
	args: { calls: [{ ...agentCall, ...usage, cost: { ...usage.cost, costUsd: "0.000497" } }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("<$0.01")).toBeVisible();
	},
});
export const RecordedSteps = meta.story({
	args: { calls: undefined, steps: reviewSteps },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Name the linked issue")).toBeVisible();
		await expect(canvas.queryByText("Input tokens")).toBeNull();
	},
});
export const WorkflowPractices = meta.story({
	args: { calls: [agentCall, workflowCall], practiceNames: { "explain-fix": "Explain the fix" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Explain the fix" })).toBeVisible();
	},
});
export const NoAttribution = meta.story({
	args: { calls: [agentCall] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});
