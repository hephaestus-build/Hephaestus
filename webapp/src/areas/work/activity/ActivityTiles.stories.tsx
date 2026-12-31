import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ActivityAction } from "@/api/types.gen";
import { ActivityProvider } from "./activity-grammar";

import {
	MONTH_OVERVIEW,
	ada,
	gitLabUser,
	tallyOf,
	PREVIOUS_TALLY,
	QUIET_OVERVIEW,
	readyOverview,
	spanOf,
	SPARSE_OVERVIEW,
	YEAR_OVERVIEW,
} from "@/stories/activity-story-data";
import { activityTiles, drawnCharts, trendBlocks } from "@/stories/charts";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { overviewOf, weekStarts } from "./activity-tally";
import { ActivityTiles } from "./ActivityTiles";

/**
 * Four numbers of four different units, so four stat tiles rather than one chart: 142 comments on
 * the same axis as 1 issue would flatten the issue to nothing. Each tile is a value, a change on the
 * period before and its weekly bars over the range — on the tile's own scale from zero, each bar in
 * a faint track so an empty week reads as zero, with only the peak's value written on it. A shape to
 * read against the tile's own number, never against the tile beside it.
 */
const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: ActivityTiles,
	decorators: [withStandardPage],
	args: {
		state: readyOverview(MONTH_OVERVIEW, "30d", PREVIOUS_TALLY),
	},
});

/** How many columns a tile's chart draws: one per week, each with its track, empty or not. */
function columns(tile: HTMLElement): number {
	const lefts = [...tile.querySelectorAll("[data-slot=chart] .recharts-rectangle")].map((bar) =>
		Math.round(bar.getBoundingClientRect().left),
	);
	return new Set(lefts).size;
}

/** The peak labels a tile writes on its bars: the extreme only, never one per bar. */
function peakLabels(tile: HTMLElement): string[] {
	return [...tile.querySelectorAll(".recharts-label-list text")].map((label) => label.textContent);
}

/** The weeks a 30-day range touches, which every tile draws a column for. */
const MONTH_WEEKS = weekStarts(spanOf("30d").from, spanOf("30d").to).length;

/**
 * A reviewer's month: 1 issue, 3 merged, 12 pieces of work reviewed and 142 comments, set against
 * the month before.
 */
export const Default = meta.story({
	play: async ({ canvas, canvasElement, userEvent }) => {
		const pullRequests = canvas.getByRole("link", { name: /^Work/u });
		await expect(within(pullRequests).getByText("2 more than the previous 30 days")).toBeVisible();
		await expect(pullRequests).toHaveAccessibleDescription(
			/^3 pieces of work merged\. Busiest week .+\. 2 more than the previous 30 days$/u,
		);
		const reviews = canvas.getByRole("link", { name: /^Reviews/u });
		await expect(within(reviews).getByText("3 fewer than the previous 30 days")).toBeVisible();
		await expect(reviews).toHaveAccessibleName(
			/^Reviews\s*12\s*reviewed\s*3 fewer than the previous 30 days\s*11 approvals\s*,\s*3 reviews requesting changes\s*,\s*4 comment-only reviews$/u,
		);
		// The time frame under the bars ends today.
		await expect(within(reviews).getByText("Today")).toBeVisible();
		await expect(within(reviews).getByText("UTC weeks")).toBeVisible();
		await drawnCharts(canvasElement);
		for (const tile of within(pullRequests.closest("ul") ?? canvasElement).getAllByRole("link")) {
			await expect(peakLabels(tile)).toHaveLength(1);
			await expect(columns(tile)).toBe(MONTH_WEEKS);
		}
		await expect(canvas.getByRole("link", { name: /^Issues\s*1\s*opened/u })).toBeVisible();
		await expect(activityTiles(canvasElement)).toEqual(["Work", "Reviews", "Comments", "Issues"]);
		await expect(canvas.getAllByRole("figure")).toHaveLength(4);
		await expect(canvas.getByRole("figure", { name: "18 reviews issued" })).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: "Week" }));
		await expect(
			canvas.getByRole("figure", { name: /^18 reviews issued\. Busiest week/u }),
		).toBeVisible();
	},
});

/** A page that counts the requests elsewhere: no tile of them, and no block of them in the trend under the tiles. */
export const WithoutRequests = meta.story({
	args: { hideRequests: true },
	play: async ({ canvasElement }) => {
		await expect(activityTiles(canvasElement)).toEqual(["Reviews", "Comments", "Issues"]);
		await expect(trendBlocks(canvasElement)).toEqual(["Reviews", "Comments", "Issues"]);
	},
});

/** The same page while the summary loads: as many shapes as it will have tiles. */
export const WithoutRequestsLoading = meta.story({
	args: { hideRequests: true, state: { status: "loading" } },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.querySelectorAll("ul[data-stale] > li")).toHaveLength(3);
	},
});

/** A quiet month: three merges in two weeks, each week a track, the busier week labelled. */
export const Sparse = meta.story({
	args: { state: readyOverview(SPARSE_OVERVIEW, "30d") },
	play: async ({ canvas, canvasElement }) => {
		const pullRequests = canvas.getByRole("link", { name: /^Work\s*3\s*merged/u });
		await drawnCharts(pullRequests);
		await expect(peakLabels(pullRequests)).toStrictEqual(["2"]);
		await expect(columns(pullRequests)).toBe(MONTH_WEEKS);
		// With no month before to set it against, the tile makes no comparison.
		await expect(within(pullRequests).queryByText(/previous 30 days/u)).not.toBeInTheDocument();
		// Nothing else happened: those tiles stay quiet and do not open.
		await expect(
			within(pullRequests.closest("ul") ?? canvasElement).getAllByRole("link"),
		).toHaveLength(2);
	},
});

/** A first week: nothing opens, and no tile draws bars for nothing. */
export const Empty = meta.story({
	args: {
		state: readyOverview({ ...QUIET_OVERVIEW, actionSeries: { days: [], weeks: [] } }, "30d"),
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
		await expect(canvas.queryByRole("tablist")).not.toBeInTheDocument();
		await expect(canvasElement.querySelectorAll("[data-slot=plot]")).toHaveLength(0);
	},
});

/** Twelve months, one column per week they touch. */
export const TwelveMonths = meta.story({
	args: { state: readyOverview(YEAR_OVERVIEW, "1y") },
	play: async ({ canvas }) => {
		const comments = canvas.getByRole("link", { name: /^Comments/u });
		await expect(comments).toHaveAccessibleDescription(/^1,692 comments\. Busiest week .+, \d+$/u);
		await drawnCharts(comments);
		await expect(columns(comments)).toBe(weekStarts(spanOf("1y").from, spanOf("1y").to).length);
		// The frame starts with its year and, like every preset, ends now.
		await expect(within(comments).getByText(/^\d+ \p{L}+ \d{4}$/u)).toBeVisible();
		await expect(within(comments).getByText("Today")).toBeVisible();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

/** While another range loads, the previous range's tiles stay, drained of colour and marked busy. */
export const Stale = meta.story({
	args: { state: { status: "ready", overview: MONTH_OVERVIEW, stale: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list")).toHaveAttribute("aria-busy", "true");
		await expect(canvas.getByRole("link", { name: /^Reviews/u })).toBeVisible();
		// A stale figure is set against nothing.
		await expect(canvas.queryByText(/previous 30 days/u)).not.toBeInTheDocument();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list")).toHaveAttribute("aria-busy", "true");
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
	},
});

const onRetry = fn();

export const Failed = meta.story({
	args: { state: { status: "error", pending: false, error: new Error("Network down"), onRetry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

const actions: ActivityAction[] = [
	{ kind: "PULL_REQUEST_MERGED", count: 1 },
	{ kind: "REVIEW_APPROVED", count: 2 },
	{ kind: "REVIEW_COMMENTED", count: 1 },
	{ kind: "COMMENTED", count: 1 },
	{ kind: "ISSUE_OPENED", count: 1 },
];
const activityWeek = { start: new Date("2026-03-09T00:00Z"), actions };
const totals = {
	counts: {
		activeWeeks: 1,
		comments: 1,
		contributions: 2,
		issuesOpened: 1,
		peopleHelped: 1,
		pullRequestsMerged: 1,
		pullRequestsOpened: 0,
		pullRequestsReviewed: 1,
	},
	breakdown: {
		approvals: 2,
		changeRequests: 0,
		codeComments: 0,
		commentReviews: 1,
		discussionComments: 1,
		issuesClosed: 0,
		pullRequestsClosed: 0,
	},
};
const member = {
	...totals,
	from: activityWeek.start,
	to: new Date("2026-03-11T00:00Z"),
	kind: "PERSON" as const,
	person: gitLabUser(ada),
	repositories: [],
	weeks: [{ start: activityWeek.start, ...totals }],
	actionSeries: {
		days: [{ start: new Date("2026-03-10T00:00Z"), actions }],
		weeks: [activityWeek],
	},
};
export const IssuedReviews = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			span: { from: member.from, to: member.to },
			overview: overviewOf(member),
			previous: {
				name: "the previous 2 days",
				tally: tallyOf({
					pullRequestsReviewed: 2,
					REVIEW_APPROVED: 1,
					REVIEW_CHANGES_REQUESTED: 1,
				}),
			},
		},
	},
	decorators: [
		(Story) => (
			<ActivityProvider value="GITLAB">
				<Story />
			</ActivityProvider>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("figure")).toHaveLength(4);
		const links = canvas.getAllByRole("link").map((link) => link.getAttribute("href"));
		for (const category of ["pull-requests", "reviews", "comments", "issues"]) {
			await expect(links).toContainEqual(expect.stringContaining(`detail=activity:${category}`));
		}
		const reviews = canvas.getByRole("link", { name: /^Reviews/u });
		await expect(reviews).toHaveAccessibleDescription(
			/^1 merge request reviewed.+1 fewer than the previous 2 days$/u,
		);
		const issued = within(canvas.getByRole("figure", { name: "3 reviews issued" }));
		await expect(issued.getByText("vs the previous 2 days").nextElementSibling).toHaveTextContent(
			"+1",
		);
		await expect(issued.getByRole("link", { name: "Items in Reviews" })).toHaveAttribute(
			"href",
			expect.stringContaining("detail=activity:reviews"),
		);
	},
});

export const LocalCategory = meta.story({
	args: { onCategory: fn() },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Reviews/u }));
		await expect(args.onCategory).toHaveBeenCalledWith("reviews");
	},
});
