import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ReviewOverview } from "@/api/types.gen";
import { drawnCharts } from "@/stories/charts";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { FEEDBACK_STAGE } from "@/app/reviews/feedback-stage";
import {
	practiceReviewOverview,
	quietPracticeReviewOverview,
	withheldReviewOverview,
	reviewOverviewScope,
} from "@/mocks/fixtures/review-overview";
import { checkCounts, feedbackCounts } from "@/mocks/fixtures/review-records";
import type { PreviousReviewPeriodState } from "./overview-section";
import { REVIEW_STAGES } from "./pipeline-stages";
import { ReviewPipeline } from "./ReviewPipeline";
import type { OverviewRegionState } from "./shared/review-states";

const PREVIOUS: ReviewOverview = {
	...quietPracticeReviewOverview,
	reviews: { complete: 30, partial: 0, failed: 0, cancelled: 0, running: 0, queued: 0 },
	checks: { ...checkCounts([]), met: 40, notMet: 30, doesNotApply: 5, couldNotDetermine: 3 },
	feedback: { ...feedbackCounts([]), delivered: 30 },
};

const READY: OverviewRegionState = {
	status: "ready",
	overview: practiceReviewOverview,
	stale: false,
};

const COURSE_DAY: ReviewOverview = {
	...practiceReviewOverview,
	feedback: {
		...feedbackCounts([]),
		delivered: 60,
		ready: 5,
		failed: 2,
		withheld: 30,
		rejected: 3,
		replaced: 20,
	},
};

function readyOf(overview: ReviewOverview): OverviewRegionState {
	return { status: "ready", overview, stale: false };
}

const PREVIOUS_READY: PreviousReviewPeriodState = {
	status: "ready",
	period: { overview: PREVIOUS },
};

/**
 * What the reviews did over the range, a tile per stage in the recipe of Activity's tiles: the
 * total, how it compares with the period of the same length before, its volume over the range, and
 * what it split into. Volume is drawn in the neutral foreground — only an outcome carries colour
 * on a practice surface — and the bars are hidden from assistive technology, since the total and
 * its legend say the same in words.
 */
const meta = preview.meta({
	component: ReviewPipeline,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		state: READY,
		previous: PREVIOUS_READY,
		previousName: "the previous 30 days",
		scope: reviewOverviewScope,
		stages: [...REVIEW_STAGES, FEEDBACK_STAGE],
	},
	argTypes: {
		stages: { control: false },
		state: { control: false },
		previous: { control: false },
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const stages = canvas.getByRole("list", { name: "Stages" });
		await expect(stages).not.toHaveAttribute("aria-busy");
		// Each total is set against the period before it, without a verdict either way.
		canvas.getByText("9 more than the previous 30 days");
		canvas.getByText("Same as the previous 30 days");
		canvas.getByText("8 fewer than the previous 30 days");
		// This preview has no workspace, so nothing links; with one, each title opens its tab
		// (TitlesOpenTheirTabs).
		await expect(within(stages).queryByRole("link")).not.toBeInTheDocument();
		within(stages).getByText("Reviews");
		// The tile counts fewer checks than the reviews beside it recorded, so it says which.
		within(stages).getByText("Counts leave out personal reviews.");
		await expect(
			within(canvas.getByRole("list", { name: "Reviews not finished yet" })).getByRole("listitem"),
		).toHaveTextContent("3 not finished yet");
		await expect(canvas.getByTitle("3 of 35 finished reviews")).toHaveTextContent("9% failed");
		await expect(canvas.queryByText(/\brunning\b/u)).not.toBeInTheDocument();
		// Every tile has the same rows: title, figure, comparison, chart, then the row of figures, so
		// the charts of the tiles side by side stand at the same height and are as tall.
		const drawn = await drawnCharts(stages);
		const charts = drawn.map((chart) => chart.getBoundingClientRect());
		await expect(charts).toHaveLength(3);
		await expect(new Set(charts.map((chart) => Math.round(chart.top))).size).toBe(1);
		await expect(new Set(charts.map((chart) => Math.round(chart.height))).size).toBe(1);
		await expect(
			within(canvas.getByRole("list", { name: "Reviews by outcome" }))
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toEqual(["31 complete", "1 partial", "3 failed", "1 canceled"]);
		await expect(
			within(canvas.getByRole("list", { name: "Feedback by delivery" }))
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toEqual([
			"1 ready",
			"14 delivered",
			"1 delivery unconfirmed",
			"4 withheld",
			"1 failed to deliver",
			"1 replaced by newer",
		]);
		await expect(
			within(canvas.getByRole("list", { name: "Checks that somebody disputes" })).getByRole(
				"listitem",
			),
		).toHaveTextContent("3 disputed");
	},
});

/**
 * Each card's title opens its tab in the card's scope: the title is where one clicks, the tabs sit
 * far above. It reads as a title, underlined on hover and focus only.
 */
export const TitlesOpenTheirTabs = meta.story({
	args: { workspaceSlug: "demo" },
	play: async ({ canvas, userEvent }) => {
		for (const [title, path] of [
			["Reviews", "/w/demo/admin/practices/reviews"],
			["Checks", "/w/demo/admin/practices/reviews/checks"],
			["Feedback", "/w/demo/admin/practices/reviews/feedback"],
		] as const) {
			// The link's name is the title alone, not the title twice or with its icon.
			const link = canvas.getByRole<HTMLAnchorElement>("link", { name: title });
			const target = new URL(link.href);
			await expect(target.pathname).toBe(path);
			// The Checks tab always shows the last 90 days, so its link names no days.
			const days =
				title === "Checks" ? [null, null] : [reviewOverviewScope.from, reviewOverviewScope.to];
			await expect([target.searchParams.get("from"), target.searchParams.get("to")]).toEqual(days);
		}
		// At rest it reads as a title, not as an underlined count.
		const checks = canvas.getByRole("link", { name: "Checks" });
		const restColor = getComputedStyle(checks).color;
		await expect(getComputedStyle(checks).textDecorationLine).toBe("none");
		// Reached by Tab like any link, and drawn as every link on the page is when focused (and
		// hovered): in the accent and underlined.
		await userEvent.tab();
		const reviews = canvas.getByRole("link", { name: "Reviews" });
		await expect(reviews).toHaveFocus();
		await expect(getComputedStyle(reviews).textDecorationLine).toBe("underline");
		await expect(getComputedStyle(reviews).color).not.toBe(restColor);
	},
});

/**
 * Replaced feedback is no loss: it leaves the withheld count and stands apart in a neutral word.
 * Why feedback was withheld is the Feedback list's to say, so the tile gives the count alone.
 */
export const WithheldCountOnly = meta.story({
	args: { state: readyOf(COURSE_DAY) },
	play: async ({ canvas }) => {
		const legend = within(canvas.getByRole("list", { name: "Feedback by delivery" }))
			.getAllByRole("listitem")
			.map((item) => item.textContent);
		await expect(legend).toContain("33 withheld");
		await expect(legend).toContain("20 replaced by newer");
		await expect(canvas.queryByText(/lost to timing/u)).not.toBeInTheDocument();
	},
});

/**
 * The period before is still on its way: each total stands, and the line its comparison will take is
 * held, so the tile does not move when it lands.
 */
export const ComparisonLoading = meta.story({
	args: { previous: { status: "loading" } },
	play: async ({ canvas, canvasElement }) => {
		canvas.getByText("78");
		await expect(canvas.queryByText(/previous 30 days/u)).not.toBeInTheDocument();
		// One held line per tile.
		await expect(canvasElement.querySelectorAll('[data-slot="skeleton"]')).toHaveLength(3);
	},
});

/** The period before could not be read: the totals stand without a comparison, and nothing is held. */
export const WithoutComparison = meta.story({
	args: {
		previous: {
			status: "error",
			pending: false,
			error: { status: 503, detail: "The overview is unavailable." },
			onRetry: () => undefined,
		},
	},
	play: async ({ canvas, canvasElement }) => {
		canvas.getByText("78");
		await expect(canvas.queryByText(/previous 30 days/u)).not.toBeInTheDocument();
		await expect(canvasElement.querySelectorAll('[data-slot="skeleton"]')).toHaveLength(0);
	},
});

/** Below the container's breakpoint the three tiles stack rather than squeezing. */
export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		canvas.getByRole("list", { name: "Stages" });
		await expectNoPageOverflow();
	},
});

/**
 * The range just changed and its counts are on their way: the previous range's stand in, drained of
 * colour and marked busy, rather than the region collapsing to skeletons. Nothing is set against
 * them — the period before belongs to the range just chosen — but its line is held for it.
 */
export const Stale = meta.story({
	args: { state: { status: "ready", overview: practiceReviewOverview, stale: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Stages" })).toHaveAttribute("aria-busy", "true");
		canvas.getByText("78");
		await expect(canvas.queryByText(/previous 30 days/u)).not.toBeInTheDocument();
	},
});

/** A quiet range: each tile is a nought with no chart and no legend. */
export const NothingReviewed = meta.story({
	args: {
		state: { status: "ready", overview: quietPracticeReviewOverview, stale: false },
		previous: {
			status: "ready",
			period: { overview: quietPracticeReviewOverview },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Same as the previous 30 days")).toHaveLength(3);
		await expect(canvas.queryByRole("list", { name: /\bby\b/u })).not.toBeInTheDocument();
		canvas.getByText("Feedback");
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Stages" })).toHaveAttribute("aria-busy", "true");
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

/**
 * A small range: the feedback tile's whole split is withheld, single counts are named without a
 * number, a total with a part missing is a lower bound, and nothing is set against the period before.
 */
export const Withheld = meta.story({
	args: { state: { status: "ready", overview: withheldReviewOverview, stale: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("At least")).toHaveLength(2);
		await expect(canvas.getByRole("list", { name: "Reviews not finished yet" })).toHaveTextContent(
			"1 not finished yet",
		);
		await expect(canvas.queryByText(/previous 30 days/u)).not.toBeInTheDocument();
		await expect(canvas.getAllByText("Gaps: Not shown")).toHaveLength(3);
		await expect(
			canvas.queryByRole("list", { name: "Feedback by delivery" }),
		).not.toBeInTheDocument();
	},
});
