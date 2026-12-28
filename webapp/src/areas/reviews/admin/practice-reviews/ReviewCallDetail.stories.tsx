import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import {
	callNames,
	quotedLines,
	agentCall,
	failedCall,
	runningCall,
	workflowCall,
	threadCalls,
} from "./review-call-fixtures";
import { ReviewCallDetail } from "./ReviewCallDetail";

const meta = preview.meta({ component: ReviewCallDetail, tags: ["autodocs"] });
export const Agent = meta.story({
	args: { call: agentCall, names: callNames },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("src/delay.ts:4 · Added · Written by Copper Fox")).toBeVisible();
		await expect(
			canvas.getByText("src/delay.ts:5 · Removed · Written by Copper Fox"),
		).toBeVisible();
		await expect(canvas.getByText("src/delay.ts:6 · Unchanged")).toBeVisible();
	},
});
export const MeasuredAttempt = meta.story({
	args: {
		call: {
			...agentCall,
			attempt: 1,
			inputTokens: 648,
			cachedTokens: 240,
			outputTokens: 137,
			cost: { priced: true, costUsd: "0.12", includesUpperBound: true },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Up to $0.12")).toBeVisible();
		await expect(canvas.getByText("648")).toBeVisible();
		await expect(canvas.getByText("240")).toBeVisible();
		await expect(canvas.getByText("137")).toBeVisible();
	},
});
export const Running = meta.story({ args: { call: runningCall } });
export const Failed = meta.story({
	args: { call: failedCall },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Time limit reached/u)).toBeVisible();
		await expect(canvas.getAllByRole("term")[0]).toHaveTextContent("Failure");
	},
});
export const WorkflowWithoutModel = meta.story({ args: { call: workflowCall } });
export const Thread = meta.story({ args: { call: threadCalls[0], names: callNames } });

export const UnknownFailure = meta.story({
	args: { call: { ...failedCall, failure: { reason: "NEW_CODE", message: "The session ended." } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The session ended.")).toBeVisible();
	},
});
export const MissingNames = meta.story({
	args: { call: threadCalls[0] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("thread · Written by Somebody in this review")).toBeVisible();
		await expect(canvas.queryByText(/owl-2/u)).toBeNull();
		await expect(canvas.getByText("state-decision")).toBeVisible();
	},
});
export const WithProblem = meta.story({
	args: {
		names: callNames,
		call: {
			...workflowCall,
			answer: {
				outcome: "NOT_MET",
				reason: "The retry policy is unclear.",
				problems: [
					{ what: "The delay has no explanation.", severity: "MAJOR", evidence: quotedLines },
				],
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Not met")).toBeVisible();
		await expect(canvas.getByText("Major")).toBeVisible();
		await expect(canvas.getByText("return retryAfter;")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Raw JSON" }));
		await expect(canvas.getByText(/"NOT_MET"/u)).toBeVisible();
	},
});
