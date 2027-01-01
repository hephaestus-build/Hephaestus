import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { secondsAfter } from "@/stories/story-clock";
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
		const list = within(canvas.getByRole("list", { name: "Review calls" }));
		await userEvent.click(canvas.getByRole("button", { name: "Show 189 more calls, 1 failed" }));
		await expect(list.getByText("Queue")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Show fewer calls" }));
		await expect(list.queryByText("Queue")).toBeNull();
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

/**
 * Two sentences above the list say where to look first. Each comes from the recorded times.
 * The name of a call opens it, also when the list holds it back under "Show more calls".
 */
export const FirstFailureAndLongestWait = meta.story({
	args: {
		calls: [
			...longCalls.slice(0, -1),
			{
				...agentCall,
				id: "slow",
				label: "Slow file",
				startedAt: secondsAfter(agentCall.askedAt, 40),
			},
			failedCall,
		],
		detail: { onSelect: fn(), state: { status: "loading" } },
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText(/^First failure:/u)).toHaveTextContent(
			/^First failure: Queue, \d.+\.$/u,
		);
		await expect(canvas.getByText(/^Longest wait:/u)).toHaveTextContent(
			/^Longest wait: Slow file, 40 s\.$/u,
		);
		await userEvent.click(canvas.getByRole("button", { name: "Queue" }));
		await expect(args.detail?.onSelect).toHaveBeenCalledWith(failedCall.id);
	},
});

/** No call failed and none waited. The list has no sentence above it. */
export const NoFailureAndNoWait = meta.story({
	args: { calls: [{ ...agentCall, startedAt: agentCall.askedAt }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Review calls" })).toBeVisible();
		await expect(canvas.queryByText(/First failure|Longest wait/u)).toBeNull();
	},
});

/** Without call details, the sentences name the calls in plain text. */
export const SentencesWithoutDetails = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^First failure:/u)).toHaveTextContent(
			/^First failure: Queue, \d.+\.$/u,
		);
		await expect(canvas.queryByRole("button", { name: "Queue" })).toBeNull();
	},
});
