import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import {
	agentCall,
	failedCall,
	workflowCall,
} from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";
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
export const UnknownUsage = meta.story({
	args: {
		calls: [
			{
				...agentCall,
				...usage,
				attempt: null,
				modelCalls: null,
				refusedAnswers: null,
				inputTokens: null,
				outputTokens: null,
				cachedTokens: null,
				cost: null,
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Input tokens")).toBeNull();
		await expect(canvas.queryByText("Cost")).toBeNull();
		await expect(canvas.getByText("—")).toBeVisible();
	},
});
export const SharedWorkflowCost = meta.story({
	args: {
		calls: [
			{
				...workflowCall,
				practiceSlugs: ["retry", "verify"],
				modelCalls: 2,
				cost: { priced: true, costUsd: "0.15", includesUpperBound: true },
			},
			{ ...agentCall, practiceSlugs: ["retry"] },
			{ ...failedCall, practiceSlugs: ["verify"] },
		],
	},
	play: async ({ canvas }) => {
		const row = within(
			canvas.getByRole("row", { name: /^Test the retry, Describe the checks 2/u }),
		);
		await expect(row.getByText("Up to $0.15")).toBeVisible();
		await expect(row.getByText("16,400")).toBeVisible();
	},
});
export const WorkflowPractices = meta.story({
	args: {
		calls: [
			{ ...agentCall, parentId: "nested" },
			{ ...workflowCall, id: "nested", parentId: workflowCall.id, practiceSlugs: [] },
			workflowCall,
		],
		practiceNames: { "explain-fix": "Explain the fix" },
	},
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

export const LaterAttempt = meta.story({
	args: {
		calls: [{ ...agentCall, ...usage, attempt: 2, modelCalls: 5, refusedAnswers: 1 }],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("row", { name: /^Test the retry 1 0 3/u })).toBeVisible();
		await expect(canvas.getByRole("columnheader", { name: "Refused answers" })).toBeVisible();
	},
});
