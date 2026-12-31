import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import {
	callNames,
	nestedCalls,
	agentCall,
	failedCall,
	phasedCalls,
	longCalls,
	threadCall,
	runningCall,
} from "./review-call-fixtures";
import { ReviewCallList } from "./ReviewCallList";

const meta = preview.meta({
	component: ReviewCallList,
	tags: ["autodocs"],
	args: { calls: phasedCalls },
});
export const Empty = meta.story({ args: { calls: [] } });
export const Thread = meta.story({
	args: {
		calls: [threadCall],
		detail: {
			selected: threadCall.id,
			onSelect: fn(),
			state: { status: "ready", call: threadCall },
		},
		names: callNames,
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Snow Owl, Blue Bee, Sky Jay")).toBeVisible();
	},
});
export const Waiting = meta.story({ args: { calls: [{ ...runningCall, startedAt: null }] } });
export const Stopped = meta.story({ args: { calls: [{ ...runningCall, state: "STOPPED" }] } });
export const SummaryOnly = meta.story({});
export const SelectCall = meta.story({
	args: { detail: { onSelect: fn(), state: { status: "loading" } } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Call details for Retry delay" }));
		await expect(args.detail?.onSelect).toHaveBeenCalledWith(agentCall.id);
	},
});
export const FailedBranch = meta.story({
	args: {
		detail: {
			selected: failedCall.id,
			state: { status: "ready", call: failedCall },
			onSelect: fn(),
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(await canvas.findByText(/workflow\.ts:18:4/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Call details for Queue" }));
		await expect(args.detail?.onSelect).toHaveBeenCalledWith(undefined);
	},
});
export const TwoHundredCalls = meta.story({
	args: { calls: longCalls },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show 189 more calls, 1 failed" }));
		await expect(canvas.getByText("Queue")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Show fewer calls" }));
		await expect(canvas.queryByText("Queue")).toBeNull();
	},
});

export const Nested = meta.story({
	args: {
		calls: nestedCalls,
		names: callNames,
		detail: { selected: agentCall.id, state: { status: "ready", call: agentCall }, onSelect: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Inspect" })).toContainElement(
			canvas.getByRole("list", { name: "Check files" }),
		);
		await expect(await canvas.findByText("What happens after a timeout?")).toBeVisible();
	},
});
