import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import {
	callNames,
	nestedCalls,
	agentCall,
	failedCall,
	reviewCalls,
	longCalls,
	threadCalls,
	runningCall,
} from "./review-call-fixtures";
import { ReviewCallList } from "./ReviewCallList";

const meta = preview.meta({
	component: ReviewCallList,
	tags: ["autodocs"],
	args: { calls: reviewCalls },
});
export const Empty = meta.story({ args: { calls: [] } });
export const Thread = meta.story({
	args: { calls: threadCalls, names: callNames },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("State the decision, Name the next step · Snow Owl, Blue Bee, Sky Jay"),
		).toBeVisible();
	},
});
export const Waiting = meta.story({ args: { calls: [{ ...runningCall, startedAt: undefined }] } });
export const ShortCall = meta.story({
	args: {
		calls: [
			{
				...agentCall,
				askedAt: "2026-02-01T10:00:00Z",
				startedAt: "2026-02-01T10:00:00.105Z",
				endedAt: "2026-02-01T10:00:00.989Z",
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Waited 105 ms")).toBeVisible();
		await expect(canvas.getByText("Ran for 884 ms")).toBeVisible();
	},
});
export const Stopped = meta.story({ args: { calls: [{ ...runningCall, status: "STOPPED" }] } });
export const SummaryOnly = meta.story({});
export const SelectCall = meta.story({
	args: { detail: { onSelect: fn() } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Call details for Retry delay" }));
		await expect(args.detail?.onSelect).toHaveBeenCalledWith(agentCall.id);
	},
});
export const FailedBranch = meta.story({
	args: { detail: { selected: failedCall.id, onSelect: fn() } },
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText(/workflow\.ts:18:4/u)).toBeVisible();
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
		detail: { selected: agentCall.id, onSelect: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Inspect" })).toContainElement(
			canvas.getByRole("list", { name: "Check files" }),
		);
		await expect(canvas.getByText("What happens after a timeout?")).toBeVisible();
	},
});
