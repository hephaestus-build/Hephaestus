import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { Card, CardContent } from "@/components/ui/card";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { practiceReviewTiming } from "./fixtures";
import { ReviewTimeCard, ServerReviewTimeCard } from "./ReviewTimeCard";

type Canvas = StoryContext["canvas"];

const EMPTY_STAGE = { count: 0, medianSeconds: null, p90Seconds: null };

/** A figure's number, by its key: "finished". */
function figureOf(canvas: Canvas, key: string) {
	return canvas
		.getByLabelText("Review time figures")
		.querySelector(`[data-figure="${key}"] [data-figure-value]`);
}

/** The typical review's stages as "label value", in their order. */
function stagesOf(canvas: Canvas) {
	return [...canvas.getByRole("list", { name: "Where the time went" }).querySelectorAll("li")].map(
		(item) => item.textContent,
	);
}

/** What the card's (i) says, read by opening it and closing it again. */
async function infoOf(canvas: Canvas) {
	await userEvent.click(canvas.getByRole("button", { name: "About review time" }));
	const dialog = await screen.findByRole("dialog", { name: "About review time" });
	const text = dialog.textContent;
	await userEvent.keyboard("{Escape}");
	return text;
}

/** The bold terms of the card's (i), in their order. */
async function termsOf(canvas: Canvas) {
	await userEvent.click(canvas.getByRole("button", { name: "About review time" }));
	const dialog = await screen.findByRole("dialog", { name: "About review time" });
	const terms = [...dialog.querySelectorAll("strong")].map((term) => term.textContent);
	await userEvent.keyboard("{Escape}");
	return terms;
}

/**
 * The review time is the second part of the Queue card, under the range's name. The figure is the
 * median of whole reviews, from the moment that started each, or its request, until the comment was
 * posted on the work; under it, its split into Until asked, Queue, Preparation, Execution and To
 * developer, the words a
 * review's trace uses. The developer's own time before they read the feedback is never part of it.
 */
const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: ReviewTimeCard,
	decorators: [
		(Story) => (
			<Card size="sm" className="max-w-xl">
				<CardContent className="@container">
					<Story />
				</CardContent>
			</Card>
		),
		withStandardPage,
	],
	args: {
		workspaceSlug: "demo",
		state: { status: "ready", timing: practiceReviewTiming, stale: false },
		label: "Last 30 days",
		during: "in the last 30 days",
		finished: {
			state: { status: "ready", total: { count: 34, missing: 0 }, stale: false },
			list: {
				list: "reviews",
				search: {
					from: "2026-09-10",
					to: "2026-10-09",
					status: ["COMPLETE", "PARTIAL", "FAILED"],
				},
			},
		},
	},
	argTypes: { state: { control: false } },
});

/**
 * The local data: the median, then its split into the four stages, which add up to it. The row under
 * it holds only what opens its reviews, the finished ones. Counts the Reviews list cannot open, such as
 * the reviews finished after the merge, are shown nowhere, not even in the (i).
 */
export const Default = meta.story({
	play: async ({ canvas, canvasElement }) => {
		// The title is no link: the Reviews tab opens the same list.
		await expect(canvas.queryByRole("link", { name: /^Review time/u })).not.toBeInTheDocument();
		const figure = canvas.getByText("median, start to comment").previousElementSibling;
		await expect(figure).toHaveTextContent("15 min");
		await expect(stagesOf(canvas)).toStrictEqual([
			"Until asked2 min",
			"Queue26 s",
			"Preparation20 s",
			"Execution12 min",
			"To developer12 s",
		]);
		// The slowest tenth is gone; what each stage runs from and to is in the (i).
		await expect(canvas.queryByText("Slowest 1 in 10")).toBeNull();
		const info = await infoOf(canvas);
		// One short line a term, each term first and bold.
		await expect(info).toContain(
			"Median of whole reviews, from what started each to its first comment posted on the work. The median excludes comments that an admin approved.",
		);
		await expect(canvas.queryByText(/^No measured/u)).toBeNull();
		await expect(info).toContain(
			"Until asked from the moment on the work that started the review to its request.",
		);
		await expect(info).toContain("They add up to the median, but are not each stage's own median.");
		const terms = await termsOf(canvas);
		await expect(terms).toEqual([
			"Median",
			"Stages",
			"Until asked",
			"Queue",
			"Preparation",
			"Execution",
			"To developer",
			"Finished",
		]);
		// Nothing about the merge: the Reviews list cannot open those reviews, so they are not shown.
		await expect(info).not.toContain("merge");
		await expect(info).toContain(
			"Finished counts the reviews created in the range that completed, failed or timed out.",
		);
		// The stages are one bar, each part as wide as its share of the median.
		const parts = [...canvasElement.querySelectorAll<HTMLElement>("[data-stage]")];
		await expect(parts.map((part) => part.dataset.stage)).toEqual([
			"asked",
			"queue",
			"preparation",
			"execution",
			"delivery",
		]);
		const widths = parts.map((part) => part.getBoundingClientRect().width);
		await expect(widths[3]).toBeGreaterThan(widths[0] ?? 0);
		await expect(widths[3]).toBeGreaterThan((widths[1] ?? 0) * 10);
		// Every review recorded its execution start, so no unsplit run is drawn or explained.
		await expect(canvas.queryByText(/not split/u)).toBeNull();
		// The finished figure is the only one, the size of every other figure of the page, and opens
		// its reviews; the reviews after the merge are no figure.
		await expect(figureOf(canvas, "finished")).toHaveClass("text-sm");
		await expect(canvas.queryByText(/after merge/u)).toBeNull();
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
});

/**
 * What finished follows the range on screen, under the range's name, first in the row of figures,
 * and opens the Reviews table filtered to those reviews.
 */
export const FinishedInTheRange = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Review time" })).toHaveTextContent(
			/^Last 30 days/u,
		);
		await expect(
			[...canvas.getByLabelText("Review time figures").querySelectorAll("li")].map(
				(figure) => figure.textContent,
			),
		).toEqual(["34 finished"]);
		// The whole figure is the link, number and word, as the outcome counts are.
		await expect(canvas.getByRole("link", { name: "34 finished" }).textContent).toBe("34 finished");
		const link = new URL(canvas.getByRole<HTMLAnchorElement>("link", { name: "34 finished" }).href);
		await expect(link.pathname).toBe("/w/demo/admin/practices/reviews");
		await expect(link.searchParams.getAll("status")).toStrictEqual([
			"COMPLETE",
			"PARTIAL",
			"FAILED",
		]);
		await expect(link.searchParams.get("from")).toBe("2026-09-10");
		await expect(await infoOf(canvas)).toContain(
			"counts the reviews created in the range that completed, failed or timed out",
		);
	},
});

/** The queue backs up: its part of the median grows, and the row says so. */
export const SlowQueue = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: {
				...practiceReviewTiming,
				total: { count: 14, medianSeconds: 545, p90Seconds: 1500 },
				totalShares: {
					asked: 0,
					queue: 240 / 545,
					preparation: 2 / 545,
					model: 300 / 545,
					runUnsplit: 0,
					posted: 3 / 545,
				},
				finishedAfterMerge: 0,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("median, start to comment").previousElementSibling,
		).toHaveTextContent("9 min");
		await expect(stagesOf(canvas)).toStrictEqual([
			"Until asked0 s",
			"Queue4 min",
			"Preparation2 s",
			"Execution5 min",
			"To developer3 s",
		]);
	},
});

export const FinishedAfterMerge = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: {
				...practiceReviewTiming,
				finishedAfterMerge: 5,
				finishedAfterMergeStartedByMerge: 2,
			},
		},
	},
	play: async ({ canvas }) => {
		// Neither a figure nor a sentence in the (i): the Reviews list cannot open exactly these.
		await expect(canvas.queryByText(/after merge/u)).toBeNull();
		await expect(await infoOf(canvas)).not.toContain("merge");
	},
});

/**
 * Twenty-one comments were ready only after the work merged. No list opens exactly those, so they are
 * neither a figure nor a sentence in the (i).
 */
export const CommentsLostToMerge = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: { ...practiceReviewTiming, feedbackWithheldAsMerged: 21 },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/lost to merge/u)).toBeNull();
		await expect(
			[...canvas.getByLabelText("Review time figures").querySelectorAll("li")].map(
				(figure) => figure.textContent,
			),
		).toEqual(["34 finished"]);
		await expect(await infoOf(canvas)).not.toContain("merge");
	},
});

const NO_TIME = {
	...practiceReviewTiming,
	asked: EMPTY_STAGE,
	queue: EMPTY_STAGE,
	preparation: EMPTY_STAGE,
	model: EMPTY_STAGE,
	posted: EMPTY_STAGE,
	total: EMPTY_STAGE,
	totalShares: null,
	totalSharesUnavailable: "NO_MEASURED_TIME" as const,
	finished: EMPTY_STAGE,
	finishedShares: null,
	finishedSharesUnavailable: "NO_MEASURED_TIME" as const,
	read: EMPTY_STAGE,
	finishedAfterMerge: 0,
};

/** No review got past the queue, so there is no time to show and nothing to warn about. */
export const NoData = meta.story({
	args: {
		state: { status: "ready", stale: false, timing: NO_TIME },
		finished: {
			state: { status: "ready", total: { count: 0, missing: 0 }, stale: false },
			list: { list: "reviews", search: { status: ["COMPLETE", "PARTIAL", "FAILED"] } },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("No measured review time in the last 30 days.");
		await expect(figureOf(canvas, "finished")).toHaveTextContent("0");
		await expect(canvas.queryByText("median, start to comment")).toBeNull();
		await expect(canvas.queryByRole("list", { name: "Where the time went" })).toBeNull();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

/**
 * Reviews finished, but none has a measured time, such as one started by an event whose time was not
 * recorded. The card says the time is missing and still counts and opens the reviews that finished.
 */
export const FinishedWithoutMeasuredTime = meta.story({
	args: {
		state: { status: "ready", stale: false, timing: NO_TIME },
		finished: {
			state: { status: "ready", total: { count: 3, missing: 0 }, stale: false },
			list: { list: "reviews", search: { status: ["COMPLETE", "PARTIAL", "FAILED"] } },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("No measured review time in the last 30 days.");
		await expect(canvas.queryByText(/No review finished/u)).toBeNull();
		await expect(canvas.getByRole("link", { name: "3 finished" })).toHaveTextContent("3");
		await expect(canvas.queryByRole("list", { name: "Where the time went" })).toBeNull();
	},
});

/**
 * No comment on the work has a measured time: the course's feedback goes to the practice pages, or
 * an admin approved every comment on the work before approval ended, which the time leaves out. Comments may
 * still have been delivered, so the card says only that their time is missing, and measures the
 * reviews to their end, never "to comment".
 */
export const NoComment = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: {
				...practiceReviewTiming,
				posted: EMPTY_STAGE,
				total: EMPTY_STAGE,
				totalShares: null,
				totalSharesUnavailable: "NO_MEASURED_TIME",
				finished: { count: 40, medianSeconds: 600, p90Seconds: 1200 },
				finishedShares: {
					asked: 0.1,
					queue: 0.01,
					preparation: 0.01,
					model: 0.88,
					runUnsplit: 0,
					posted: null,
				},
				finishedAfterMerge: 0,
			},
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("No measured time to a comment on the work in the last 30 days.");
		await expect(canvas.queryByText(/No review posted/u)).toBeNull();
		canvas.getByText("median, start to end of review");
		await expect(canvas.queryByText("median, start to comment")).toBeNull();
		await expect(await infoOf(canvas)).toContain(
			"Median of whole reviews, from what started each to the end of the review, as no time to a comment posted on the work was measured.",
		);
		// No time to a comment was measured, so there is no To developer to split off.
		await expect(stagesOf(canvas)).toStrictEqual([
			"Until asked1 min",
			"Queue6 s",
			"Preparation6 s",
			"Execution9 min",
		]);
	},
});

/**
 * Part of the range ran before reviews recorded when their execution started: their whole run is
 * its own part of the bar, "Run (not split)", and the (i) says why. Split runs stay split.
 */
export const OlderReviewsNotSplit = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: {
				...practiceReviewTiming,
				total: { count: 20, medianSeconds: 600, p90Seconds: 1200 },
				totalShares: {
					asked: 0,
					queue: 0.1,
					preparation: 0.05,
					model: 0.4,
					runUnsplit: 0.4,
					posted: 0.05,
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(stagesOf(canvas)).toStrictEqual([
			"Until asked0 s",
			"Queue1 min",
			"Preparation30 s",
			"Execution4 min",
			"Run (not split)4 min",
			"To developer30 s",
		]);
		await expect(await infoOf(canvas)).toContain(
			"Run (not split) the whole run of older reviews that did not record when their execution started.",
		);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		canvas.getByText("Loading the review time…");
	},
});

export const LoadError = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		canvas.getByText("We could not load the review time");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

/** The previous range's figures, drained of colour, while the range just chosen loads. */
export const Stale = meta.story({
	args: { state: { status: "ready", timing: practiceReviewTiming, stale: true } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("median, start to comment").closest("[aria-busy]"),
		).toHaveAttribute("aria-busy", "true");
	},
});

export const Narrow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		canvas.getByText("median, start to comment");
		await expectNoPageOverflow();
	},
});

/** The link and the line about the stages keep their contrast on the dark surface. */
export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(figureOf(canvas, "finished")).toHaveTextContent("34");
	},
});

const WITHHELD_STAGE = { count: null, medianSeconds: null, p90Seconds: null };

export const CommentTimeWithheld = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: {
				...practiceReviewTiming,
				posted: WITHHELD_STAGE,
				total: WITHHELD_STAGE,
				totalShares: null,
				totalSharesUnavailable: "WITHHELD",
				finished: { count: 10, medianSeconds: 600, p90Seconds: 1200 },
				finishedShares: null,
				finishedSharesUnavailable: "WITHHELD",
			},
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("median, start to end of review");
		canvas.getByText("Time to a comment on the work is not shown for this range.");
		canvas.getByText("The stage breakdown includes a group with fewer than 5 reviews.");
		await expect(await infoOf(canvas)).toContain(
			"Time to a comment would reveal timing from fewer than 5 reviews.",
		);
	},
});

export const CompletionSplitWithheld = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: {
				...practiceReviewTiming,
				finishedShares: null,
				finishedSharesUnavailable: "WITHHELD",
			},
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("median, start to comment");
		await expect(canvas.getByRole("list", { name: "Where the time went" })).toBeVisible();
		await expect(await infoOf(canvas)).toContain(
			"The breakdown to review completion includes a group with fewer than 5 reviews.",
		);
	},
});

/** Fewer than five reviews were measured: the card gives no time and does not say there was none. */
export const Withheld = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: {
				...NO_TIME,
				finished: WITHHELD_STAGE,
				finishedSharesUnavailable: "WITHHELD",
				total: WITHHELD_STAGE,
				totalSharesUnavailable: "WITHHELD",
				finishedAfterMerge: null,
			},
		},
		finished: {
			state: { status: "ready", total: null, stale: false },
			list: { list: "reviews", search: { status: ["COMPLETE", "PARTIAL", "FAILED"] } },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("Review time is not shown for this range.");
		await expect(figureOf(canvas, "finished")).toHaveTextContent("Not shown");
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

/** The median is shown, and a stage read from fewer than five reviews takes the whole split. */
export const WithheldSplit = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: {
				...practiceReviewTiming,
				totalSharesUnavailable: "WITHHELD",
				totalShares: null,
			},
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("median, start to comment");
		canvas.getByText("The stage breakdown includes a group with fewer than 5 reviews.");
		await expect(canvas.queryByRole("list", { name: "Where the time went" })).toBeNull();
	},
});

/** The retry replaced the times needed for the split. The median is still shown. */
export const RetriedReviews = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: {
				...NO_TIME,
				finishedSharesUnavailable: "RETRIED",
				finished: { count: 5, medianSeconds: 54, p90Seconds: 80 },
			},
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("median, start to end of review");
		canvas.getByText("The stage times are unavailable because reviews were retried.");
		await expect(canvas.queryByRole("list", { name: "Where the time went" })).toBeNull();
	},
});

export const NoStageTimes = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			timing: {
				...NO_TIME,
				finished: { count: 5, medianSeconds: 54, p90Seconds: 80 },
			},
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("median, start to end of review");
		canvas.getByText("There is no measured stage time to split.");
		await expect(canvas.queryByRole("list", { name: "Where the time went" })).toBeNull();
	},
});

export const ServerTiming = meta.story({
	render: () => (
		<ServerReviewTimeCard
			label="Last 7 days"
			during="in the last seven complete days"
			state={{
				status: "ready",
				timing: {
					samples: 27,
					medianSeconds: 240,
					queueShare: 0.25,
					preparationShare: 0.25,
					executionShare: 0.5,
				},
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("median, submission to end of attempt")).toBeVisible();
		await expect(stagesOf(canvas)).toHaveLength(3);
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
