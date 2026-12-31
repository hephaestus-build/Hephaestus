import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import {
	callNames,
	quotedLines,
	agentCall,
	failedCall,
	runningCall,
	workflowCall,
	threadCall,
} from "./review-call-fixtures";
import { ReviewCallDetail } from "./ReviewCallDetail";

const meta = preview.meta({ component: ReviewCallDetail, tags: ["autodocs"] });
export const Agent = meta.story({
	args: { state: { status: "ready", call: agentCall }, names: callNames },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("src/delay.ts:4 · Added · Written by Copper Fox")).toBeVisible();
		await expect(
			canvas.getByText("src/delay.ts:5 · Removed · Written by Copper Fox"),
		).toBeVisible();
		await expect(canvas.getByText("src/delay.ts:6 · Unchanged")).toBeVisible();
		await expect(canvas.getByText("return retryAfter;").parentElement).toHaveAttribute(
			"data-variant",
			"added",
		);
		await expect(canvas.getByText("return 0;").parentElement).toHaveAttribute(
			"data-variant",
			"removed",
		);
	},
});
export const Running = meta.story({ args: { state: { status: "ready", call: runningCall } } });
export const Failed = meta.story({
	args: { state: { status: "ready", call: failedCall } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/reached its time limit/u)).toBeVisible();
	},
});
export const WorkflowWithoutModel = meta.story({
	args: { state: { status: "ready", call: workflowCall } },
});
export const Thread = meta.story({
	args: { state: { status: "ready", call: threadCall }, names: callNames },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Snow Owl")).toBeVisible();
		await expect(canvas.getByText("Blue Bee")).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
});
export const Deleted = meta.story({
	args: { state: { status: "ready", call: { ...agentCall, contentState: "DELETED" } } },
});
export const Hidden = meta.story({
	args: { state: { status: "ready", call: { ...agentCall, contentState: "HIDDEN" } } },
});
export const MissingNames = meta.story({
	args: { state: { status: "ready", call: threadCall } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("thread · Written by Somebody in this review")).toBeVisible();
		await expect(canvas.queryByText(/owl-2/u)).toBeNull();
		await expect(canvas.getAllByText("state-decision")[0]).toBeVisible();
	},
});
export const WithProblem = meta.story({
	args: {
		names: callNames,
		state: {
			status: "ready",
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
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Not met")).toBeVisible();
		await expect(canvas.getByText("Major")).toBeVisible();
		await expect(canvas.getByText("return retryAfter;")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Raw JSON" }));
		await expect(canvas.getByText(/"NOT_MET"/u)).toBeVisible();
	},
});

export const RecordedStep = meta.story({
	args: {
		state: {
			status: "ready",
			call: { ...agentCall, answer: { run: "private-id", detailId: "private-id" } },
			record: "Read README.md.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Read README.md.")).toBeVisible();
		await expect(canvas.queryByText(/private-id/u)).toBeNull();
	},
});
export const RemovedStep = meta.story({
	args: { state: { status: "ready", call: agentCall, record: null } },
});
