import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { InlineLink } from "@/components/ui/inline-link";
import { ITEM_KIND } from "@/lib/item-kinds";
import { withStandardPage } from "@/stories/decorators";
import {
	NO_CODE_MEASURES,
	TOOL_NAMES,
	overviewOf,
	toolCardNames,
} from "@/stories/overview-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, STORY_NOW } from "@/stories/story-clock";
import { overviewWorld, worldOverview } from "@/stories/world-overview";
import { TOOLS } from "@/stories/world/world-types";

import { WorkOverview } from "./WorkOverview";

const opened = fn();
const link = (target: string) => (
	<InlineLink
		tone="inherit"
		onClick={() => {
			opened(target);
		}}
	/>
);
const links = {
	listLink: (query: string) => link(`list:${query}`),
	chartLink: (chart: string, provider?: string) =>
		link(provider === undefined ? `chart:${chart}` : `chart:${chart}:${provider}`),
};

// The story world with the amounts and the extremes of real work, on the story clock.
const WORLD = overviewWorld();
/** The busiest repository: most of the open pull requests, and the huge one. */
const REPOSITORY = "gh:a/tidewater";

/**
 * The Overview of the Work page, over its table: one card per connected tool, then the charts in a
 * fixed order behind "Show all charts". Every number and mark opens the work that it counts. A
 * card or chart with no data is absent: it has no heading and no empty state. No number adds two
 * tools.
 *
 * Every story but the states reads the story world, so each chart shows amounts in the shape of
 * real work: five tools, 26 weeks, requests that are open for a day and for a year.
 */
const meta = preview.meta({
	component: WorkOverview,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	decorators: [
		(Story) => (
			<PageLayout>
				<PageHeader title="Work" />
				<Story />
			</PageLayout>
		),
		withStandardPage,
	],
	args: {
		state: { status: "ready", overview: worldOverview(WORLD) },
		...links,
	},
});

/**
 * The whole workspace: one card per connected tool with that tool's own counts, and every chart
 * behind "Show all charts", each under the name of its tool.
 */
export const Workspace = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Overview", level: 2 })).toBeVisible();
		await expect(canvas.queryAllByRole("heading", { level: 3 })).toHaveLength(0);
		for (const tool of ["GitHub", "GitLab", "Slack", "Outline"]) {
			await expect(canvas.getByRole("button", { name: tool })).toBeVisible();
		}
		// The card of a code tool starts with its first count, in the word of the tool. The
		// lane of its requests that wait for a review has the name of its type.
		await expect(canvas.getByText("opened pull requests")).toBeVisible();
		await expect(canvas.getByText("opened merge requests")).toBeVisible();
		await expect(canvas.getByText(/pull requests with review requested/u)).toBeVisible();
		opened.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "GitHub" }));
		await expect(opened).toHaveBeenLastCalledWith("chart:measures:GITHUB");
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		await expect(await canvas.findByRole("button", { name: "Show fewer charts" })).toBeVisible();
		await expect(
			canvas.getByRole("heading", { name: /^Pull requests.*open$/u, level: 4 }),
		).toBeVisible();
		await expect(
			canvas.getByRole("heading", { name: /^Merge requests.*open$/u, level: 4 }),
		).toBeVisible();
		// The name of a lane opens its requests, and "Show all" every open request of the type.
		const lanes = canvas.getByRole("list", { name: "Open pull requests" });
		await userEvent.click(within(lanes).getByRole("button", { name: "Review requested" }));
		await expect(opened).toHaveBeenLastCalledWith("list:status=review&type=github.pull_request");
		await userEvent.click(canvas.getByRole("button", { name: "Show all pull requests" }));
		await expect(opened).toHaveBeenLastCalledWith(
			"list:status=review&status=open&status=changes&status=merge&status=failed&status=draft&type=github.pull_request",
		);
		// A lane has its count and one mark, at the age of its oldest request.
		await expect(lanes.querySelectorAll("[title^='Oldest: ']")).toHaveLength(
			within(lanes).getAllByRole("button").length,
		);
		// The heading of a chart opens its detail.
		await userEvent.click(canvas.getByRole("button", { name: "Activity" }));
		await expect(opened).toHaveBeenLastCalledWith("chart:measures");
	},
});

/**
 * "Show all charts" opens the time to merge, the calendar and the code reviews.
 */
export const AllCharts = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("heading", { name: "Time to merge" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		await expect(await canvas.findByRole("heading", { name: "Time to merge" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Code reviews" })).toBeVisible();
	},
});

const EVERY_BLOCK = worldOverview(WORLD);

/** What the first read gives: the cards, the open work and the counts of the period. */
const FIRST_READ = { ...EVERY_BLOCK, flows: undefined, years: undefined, reviewing: undefined };

/** Nobody has opened the other charts yet, so the page has not read them. */
export const OtherChartsUnread = meta.story({
	args: {
		state: { status: "ready", overview: { period: EVERY_BLOCK.period } },
		charts: { open: false, onOpenChange: fn(), rest: "unread" },
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		await expect(args.charts?.onOpenChange).toHaveBeenCalledWith(true);
	},
});

/** The charts of the first read stand while the others load under them. */
export const OtherChartsLoading = meta.story({
	args: {
		state: { status: "ready", overview: FIRST_READ },
		charts: { open: true, onOpenChange: fn(), rest: "loading" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Activity" })).toBeVisible();
		canvas.getByText("Loading the charts…");
		await expect(canvas.queryByText("There are no more charts")).toBeNull();
	},
});

/** The alert over the overview says that charts are missing, so nothing here says that there are none. */
export const OtherChartsFailed = meta.story({
	args: {
		state: { status: "ready", overview: { period: EVERY_BLOCK.period } },
		charts: { open: true, onOpenChange: fn(), rest: "failed" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Show fewer charts" })).toBeVisible();
		await expect(canvas.queryByText("There are no more charts")).toBeNull();
	},
});

/** Every read has answered, and no tool has anything to draw. */
export const NoOtherCharts = meta.story({
	args: {
		state: { status: "ready", overview: { period: EVERY_BLOCK.period } },
		charts: { open: true, onOpenChange: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("There are no more charts")).toBeVisible();
	},
});

/**
 * The cards of five tools share the width of the page: the first row holds `inFirstRow` cards and
 * ends where the page ends.
 */
async function expectCardsFillTheRow(page: HTMLElement, inFirstRow: number) {
	const cards = [...page.querySelectorAll<HTMLElement>("[data-slot=card]")];
	const row = cards[0]?.parentElement?.getBoundingClientRect();
	const boxes = cards.map((card) => card.getBoundingClientRect());
	const first = boxes.filter(({ top }) => top === boxes[0]?.top);
	await expect(cards).toHaveLength(5);
	await expect(first).toHaveLength(inFirstRow);
	await expect(Math.round(first.at(-1)?.right ?? 0)).toBe(Math.round(row?.right ?? -1));
	await expect(new Set(boxes.map(({ width }) => Math.round(width))).size).toBe(1);
}

/** The cards of one row have other numbers of lines over their charts: the charts start and end on one line. */
async function expectChartsOnOneLine(page: HTMLElement) {
	const charts = [...page.querySelectorAll("[data-slot=card] [data-slot=plot]")].map((chart) =>
		chart.getBoundingClientRect(),
	);
	await expect(charts).toHaveLength(5);
	await expect(new Set(charts.map(({ top }) => Math.round(top))).size).toBe(1);
	await expect(new Set(charts.map(({ bottom }) => Math.round(bottom))).size).toBe(1);
}

/**
 * The read gives the counts of the tools in another order: the cards keep the order of the
 * registry. On a desktop the five cards stand in one row, and their charts on one line.
 */
export const ToolCardsInRegistryOrder = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				...EVERY_BLOCK,
				measures: [...TOOLS]
					.reverse()
					.flatMap((tool) =>
						(EVERY_BLOCK.measures ?? []).filter(({ provider }) => provider === tool),
					),
			},
		},
	},
	play: async ({ canvasElement }) => {
		const names = toolCardNames(canvasElement);
		await expect(names).toEqual(TOOL_NAMES);
		await expectCardsFillTheRow(canvasElement, 5);
		await expectChartsOnOneLine(canvasElement);
	},
});

const countedOnly = (...tools: string[]) =>
	EVERY_BLOCK.measures?.filter(({ provider }) => tools.includes(provider));

/**
 * Four tools without a number, each with its own reason in one line: no chart and never a zero.
 * GitLab has its other counts and says which work the reader cannot see.
 */
export const ToolCardsNotCounted = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				...EVERY_BLOCK,
				openWork: undefined,
				measures: countedOnly("GITLAB")?.filter(({ kind }) => kind === ITEM_KIND.mergeRequest),
				gaps: [
					{ provider: "GITHUB", reason: "INCOMPLETE", types: ["pull requests", "issues"] },
					{ provider: "GITLAB", reason: "NO_ACCESS", types: ["issues"] },
					{ provider: "SLACK", reason: "UNAVAILABLE", types: ["threads"] },
					{ provider: "OUTLINE", reason: "NO_ACCESS", types: ["documents"] },
					{ provider: "FIGMA", reason: "UNAVAILABLE", types: ["boards"] },
				],
			},
		},
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(toolCardNames(canvasElement)).toEqual(TOOL_NAMES);
		await expect(
			canvas.getAllByText("Hephaestus cannot count the activity of this tool yet"),
		).toHaveLength(2);
		await expect(
			canvas.getByText("A connection of this tool did not answer in full, so there are no counts"),
		).toBeVisible();
		await expect(canvas.getByText("You have no access to documents here")).toBeVisible();
		await expect(canvas.getByText("You have no access to issues here")).toBeVisible();
		// Only GitLab has numbers, so only its card has a chart and opens one.
		await expect(canvasElement.querySelectorAll("[data-slot=card] .type-display")).toHaveLength(1);
		await expect(canvas.getByRole("button", { name: "GitLab" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Slack" })).toBeNull();
	},
});

/** The history of GitHub is not complete, so its card says that its counts can be low. No other card does. */
export const ToolCardsIncompleteHistory = meta.story({
	args: {
		state: { status: "ready", overview: { ...EVERY_BLOCK, incompleteHistory: ["GITHUB"] } },
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(toolCardNames(canvasElement)).toEqual(TOOL_NAMES);
		await expect(canvas.getAllByText(/^The history of/u).map((line) => line.textContent)).toEqual([
			"The history of GitHub is not complete, so its counts can be low.",
		]);
	},
});

/**
 * No work of GitHub and Slack in the period. The history of GitHub is not complete, so its card has
 * only that line and no zero. The history of Slack is complete, so Slack has no card.
 */
export const ToolCardsIncompleteHistoryWithoutWork = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				...EVERY_BLOCK,
				incompleteHistory: ["GITHUB"],
				measures: EVERY_BLOCK.measures?.map((measure) =>
					["GITHUB", "SLACK"].includes(measure.provider) ? { ...measure, total: 0 } : measure,
				),
			},
		},
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(toolCardNames(canvasElement)).toEqual(
			TOOL_NAMES.filter((name) => name !== "Slack"),
		);
		const line = canvas.getByText(
			"The history of GitHub is not complete, so its counts can be low.",
		);
		await expect(line.closest("[data-slot=card]")).toHaveTextContent(
			/^GitHub\s*The history of GitHub is not complete, so its counts can be low\.$/u,
		);
	},
});

/** One piece of work: each count has the word for one. */
export const ToolCardsOne = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				...EVERY_BLOCK,
				measures: countedOnly("GITHUB", "SLACK")?.map((measure) => ({ ...measure, total: 1 })),
				openWork: EVERY_BLOCK.openWork
					?.filter(({ provider }) => provider === "GITHUB")
					.map((type) => ({
						...type,
						lanes: type.lanes.map((lane) => ({ ...lane, count: 1 })),
					})),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("opened pull request")).toBeVisible();
		await expect(canvas.getByText("thread with a new message")).toBeVisible();
		await expect(canvas.getByText(/pull request with review requested/u)).toBeVisible();
	},
});

/** The first counts of the cards in two and in four digits: the sizes that broke into two lines. */
const TWO_AND_FOUR_DIGITS = {
	status: "ready",
	overview: {
		...EVERY_BLOCK,
		measures: EVERY_BLOCK.measures?.map((measure, index) => ({
			...measure,
			total: index % 2 === 0 ? 26 : 4826,
		})),
	},
} as const;

/** A number stands on one line and starts the line of its words, however narrow its card is. */
async function expectNumbersOnOneLine(page: HTMLElement) {
	const numbers = [...page.querySelectorAll<HTMLElement>("[data-slot=card] .type-display")];
	await expect(numbers).toHaveLength(5);
	const lines = numbers.map((number) => {
		const text = document.createRange();
		// The number inside its link: the box of the link starts higher than the text.
		text.selectNodeContents(number.querySelector("button") ?? number);
		return new Set([...text.getClientRects()].map(({ top }) => Math.round(top))).size;
	});
	await expect(lines).toEqual([1, 1, 1, 1, 1]);
}

/**
 * Five cards in the narrowest row that holds them, as beside the sidebar on a screen of 1,360
 * pixels. The words of a count take a second line, and its number never breaks.
 */
export const ToolCardsLongNumbers = meta.story({
	args: { state: TWO_AND_FOUR_DIGITS },
	decorators: [
		(Story) => (
			<div className="w-256">
				<Story />
			</div>
		),
	],
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getAllByText("4,826").length).toBeGreaterThan(0);
		await expectCardsFillTheRow(canvasElement, 5);
		await expectNumbersOnOneLine(canvasElement);
	},
});

/** The widest page is no wider than a desktop: the cards stay in one row. */
export const ToolCardsWide = meta.story({
	globals: { viewport: { value: "wide" } },
	play: async ({ canvasElement }) => {
		await expectCardsFillTheRow(canvasElement, 5);
	},
});

/** A tablet: three cards in a row, each as wide as a third of the page. */
export const ToolCardsTablet = meta.story({
	globals: { viewport: { value: "tablet" } },
	play: async ({ canvasElement }) => {
		await expectCardsFillTheRow(canvasElement, 3);
	},
});

/** A phone: one card in a row. */
export const ToolCardsPhone = meta.story({
	args: { state: TWO_AND_FOUR_DIGITS },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvasElement }) => {
		await expectCardsFillTheRow(canvasElement, 1);
		await expectNumbersOnOneLine(canvasElement);
		await expectNoPageOverflow();
	},
});

const NO_CODE = new Set(["SLACK", "OUTLINE"]);
const { openWork: _, flows: __, reviewing: ___, ...everyTool } = worldOverview(WORLD);

/**
 * A workspace with Slack and Outline and no code: a card for each of the two, and among the charts
 * no chart of requests, because no tool supplies states or steps.
 */
export const SlackAndOutlineOnly = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				...everyTool,
				measures: everyTool.measures?.filter(({ provider }) => NO_CODE.has(provider)),
				years: everyTool.years?.filter(({ provider }) => NO_CODE.has(provider)),
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "Slack" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Outline" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "GitHub" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		await expect(await canvas.findByRole("heading", { name: "Activity" })).toBeVisible();
		for (const absent of ["Open work", "Time to merge", "Code reviews"]) {
			await expect(canvas.queryByRole("heading", { name: absent })).toBeNull();
		}
		await expect(canvas.queryByText(/pull request|merge request/iu)).toBeNull();
	},
});

/**
 * The imported history of Slack starts inside the earlier period, so the server gives no number
 * for it and its row has none. Outline had no published document then, which is a zero.
 */
export const HistoryShorterThanEarlierPeriod = meta.story({
	args: {
		charts: { open: true, onOpenChange: fn() },
		state: {
			status: "ready",
			overview: overviewOf({
				measures: NO_CODE_MEASURES.map((measure) =>
					measure.provider === "SLACK" ? { ...measure, previous: undefined } : measure,
				),
			}),
		},
	},
	play: async ({ canvas }) => {
		const activity = within(canvas.getByRole("table", { name: "Activity" }));
		const cellsOf = (name: RegExp) =>
			within(activity.getByRole("row", { name }))
				.getAllByRole("cell")
				.map((cell) => cell.textContent);
		await expect(cellsOf(/^Threads with new messages/u)).toEqual([
			"Threads with new messages",
			"41",
			"",
		]);
		await expect(cellsOf(/^Published documents/u)).toEqual(["Published documents", "7", "0"]);
		await expect(cellsOf(/^Revised documents/u)).toEqual(["Revised documents", "19", "12"]);
	},
});

/** On a phone the page has no sideways scroll, and a head of "Activity" breaks only between its words. */
export const WorkspacePhone = meta.story({
	args: { charts: { open: true, onOpenChange: fn() } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const head = within(canvas.getByRole("table", { name: "Activity" })).getByRole("columnheader", {
			name: /^Previous/u,
		});
		const text = document.createRange();
		text.selectNodeContents(head);
		const lines = new Set([...text.getClientRects()].map(({ top }) => Math.round(top)));
		await expect(lines.size).toBeLessThanOrEqual(head.textContent.split(" ").length);
	},
});

/** One repository: one tool. */
export const Repository = meta.story({
	args: {
		charts: { open: true, onOpenChange: fn() },
		state: { status: "ready", overview: worldOverview(WORLD, { placeId: REPOSITORY }) },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: /^Merge requests/u, level: 4 })).toBeNull();
		await expect(
			canvas.getByRole("heading", { name: /^Pull requests.*open$/u, level: 4 }),
		).toBeVisible();
	},
});

/** A Slack channel: no requests and no reviews. Its messages are its one count. */
export const Channel = meta.story({
	args: {
		charts: { open: true, onOpenChange: fn() },
		state: { status: "ready", overview: worldOverview(WORLD, { placeId: "sl:dev-core" }) },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: /^Pull requests/u, level: 4 })).toBeNull();
		await expect(canvas.getByRole("heading", { name: "Activity" })).toBeVisible();
		await expect(canvas.getByText("Threads with new messages")).toBeVisible();
	},
});

/** Eight times the work and eighty people: the counts reach four digits. */
export const LargeWorkspace = meta.story({
	// The large world takes most of a second to build, so only this story builds it.
	render: (args) => (
		<WorkOverview
			{...args}
			state={{ status: "ready", overview: worldOverview(overviewWorld("large")) }}
		/>
	),
	args: { charts: { open: true, onOpenChange: fn() } },
});

/** A workspace with no work yet: the overview is absent. */
export const NothingYet = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				period: {
					label: "Last 30 days",
					previous: "Previous 30 days",
					span: { from: daysBefore(30), to: new Date(STORY_NOW) },
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Overview" })).toBeNull();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const ErrorState = meta.story({
	name: "Error",
	args: {
		state: {
			status: "error",
			error: new Error("Request failed"),
			onRetry: fn(),
			pending: false,
		},
	},
});
