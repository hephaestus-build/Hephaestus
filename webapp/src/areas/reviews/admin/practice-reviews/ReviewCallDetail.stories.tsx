import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import {
	agentCall,
	failedCall,
	runningCall,
	workflowCall,
	threadCalls,
} from "./review-call-fixtures";
import { ReviewCallDetail } from "./ReviewCallDetail";

const meta = preview.meta({ component: ReviewCallDetail, tags: ["autodocs"] });
export const Agent = meta.story({
	args: { call: agentCall },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("src/delay.ts:4 · Added · Written by fox-7")).toBeVisible();
		await expect(canvas.getByText("src/delay.ts:5 · Removed · Written by fox-7")).toBeVisible();
		await expect(canvas.getByText("src/delay.ts:6 · Unchanged")).toBeVisible();
	},
});
export const Running = meta.story({ args: { call: runningCall } });
export const Failed = meta.story({ args: { call: failedCall } });
export const WorkflowWithoutModel = meta.story({ args: { call: workflowCall } });
export const Thread = meta.story({ args: { call: threadCalls[0] } });
