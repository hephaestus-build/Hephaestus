import type { StoryContext } from "@storybook/react-vite";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withWidePage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { hoursBefore, minutesBefore } from "@/stories/story-clock";

import {
	busyReviewQueue,
	idleReviewQueue,
	practiceReviewTiming,
	reviewQueueHead,
} from "./fixtures";
import type { ReviewListTarget } from "./review-outcomes";
import { ReviewQueueCard } from "./ReviewQueueCard";

type Canvas = StoryContext["canvas"];

/** The two parts of the card, now and the range, by their regions. */
/** A line of figures as each figure's words: "2 running". */
function figuresIn(canvas: Canvas, name: string) {
	return [...canvas.getByRole("list", { name }).querySelectorAll("li")].map(
		(figure) => figure.textContent,
	);
}

function partsOf(canvas: Canvas) {
	return [
		canvas.getByRole("region", { name: "The queue" }).getBoundingClientRect(),
		canvas.getByRole("region", { name: "Review time" }).getBoundingClientRect(),
	] as const;
}

const FINISHED_LIST: ReviewListTarget = {
	list: "reviews",
	search: { from: "2026-09-10", to: "2026-10-09", status: ["COMPLETE", "PARTIAL", "FAILED"] },
};

/**
 * The Queue card of the overview: the queue now on the left, the selected range on the right, side
 * by side from a medium width and one above the other below it.
 */
const meta = preview.meta({
	component: ReviewQueueCard,
	decorators: [withWidePage],
	args: {
		workspaceSlug: "demo",
		queue: { status: "ready", queue: busyReviewQueue },
		timing: { status: "ready", timing: practiceReviewTiming, stale: false },
		finished: {
			state: { status: "ready", total: { count: 34, missing: 0 }, stale: false },
			list: FINISHED_LIST,
		},
		label: "Last 30 days",
		during: "in the last 30 days",
	},
	argTypes: { queue: { control: false }, timing: { control: false }, finished: { control: false } },
});

/**
 * Two running, five waiting, the oldest for four minutes; the range's median and its stages. The
 * two parts sit side by side, the range on the right, level with the queue.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const [now, range] = partsOf(canvas);
		await expect(range.left).toBeGreaterThan(now.right);
		await expect(Math.abs(range.top - now.top)).toBeLessThan(2);
	},
});

/**
 * The test workspace as an admin sees it: two reviews run, one is held for budget and nothing
 * waits; 272 reviews finished, three comments were lost to the merge and twelve reviews finished
 * after it, two of them started by the merge.
 */
export const TestWorkspace = meta.story({
	args: {
		queue: {
			status: "ready",
			queue: {
				...idleReviewQueue,
				running: 2,
				heldForBudget: 1,
				finishedLastDay: 30,
				finishedPerHourLastDay: 1.25,
				head: [
					{ ...reviewQueueHead.runningLong, since: hoursBefore(39) },
					{ ...reviewQueueHead.runningShort, since: hoursBefore(38) },
					{ ...reviewQueueHead.waitingLong, heldForBudget: true, since: hoursBefore(42) },
				],
			},
		},
		timing: {
			status: "ready",
			stale: false,
			timing: {
				...practiceReviewTiming,
				total: { count: 120, medianSeconds: 660, p90Seconds: 1500 },
				totalShares: {
					asked: 17 / 660,
					queue: 60 / 660,
					preparation: 60 / 660,
					model: 511 / 660,
					runUnsplit: 0,
					posted: 12 / 660,
				},
				finishedAfterMerge: 12,
				finishedAfterMergeStartedByMerge: 2,
				feedbackWithheldAsMerged: 3,
			},
		},
		finished: {
			state: { status: "ready", total: { count: 272, missing: 0 }, stale: false },
			list: FINISHED_LIST,
		},
	},
	play: async ({ canvas }) => {
		await expect(figuresIn(canvas, "Queue now")).toEqual([
			"2 running",
			"Needs a look: 1 on hold for budget",
		]);
		// Nothing waits, so there is no oldest wait to tell.
		await expect(canvas.queryByText(/oldest wait/u)).toBeNull();
		// A held review says how long it has waited since its request, not "0 s".
		await expect(
			canvas.getByRole("table", { name: "First in the queue" }).querySelectorAll("tbody tr")[2],
		).toHaveTextContent("On hold1 d 18 h");
		// Only what opens its reviews is a figure; the merge's share is said in the (i).
		await expect(figuresIn(canvas, "Review time figures")).toEqual(["272 finished"]);
		// Running and finished counts open their reviews.
		for (const name of ["2 running", "272 finished"]) {
			canvas.getByRole("link", { name });
		}
	},
});

/** An empty queue takes one line. */
export const Idle = meta.story({
	args: {
		queue: { status: "ready", queue: idleReviewQueue },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByLabelText("Queue now")).toBeNull();
		await expect(
			canvas.getByText("No reviews are waiting, running or on hold for budget."),
		).toBeVisible();
	},
});

/** The oldest has waited three quarters of an hour: the wait is marked, and opens that review. */
export const LongWait = meta.story({
	args: {
		queue: {
			status: "ready",
			queue: {
				...busyReviewQueue,
				oldestWaitingSince: minutesBefore(45),
				head: [{ ...reviewQueueHead.waitingLong, since: minutesBefore(45) }],
			},
		},
	},
});

/** Both halves load. */
export const Loading = meta.story({
	args: {
		queue: { status: "loading" },
		timing: { status: "loading" },
		finished: { state: { status: "loading" }, list: FINISHED_LIST },
	},
});

/** On a phone the range goes under the queue, and nothing runs off the page. */
export const Narrow = meta.story({
	args: TestWorkspace.input.args,
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const [now, range] = partsOf(canvas);
		await expect(range.top).toBeGreaterThanOrEqual(now.bottom);
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	args: TestWorkspace.input.args,
	globals: { theme: "dark" },
});
