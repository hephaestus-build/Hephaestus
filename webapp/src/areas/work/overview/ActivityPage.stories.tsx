import { Link } from "@tanstack/react-router";
import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { loadActivityLists } from "@/areas/work/activity/activity-lists";
import { board, notes, thread } from "@/stories/integrations/examples";

import { openWorkTableState } from "@/areas/work/open-work-table";
import { WorkScopeControl } from "@/areas/work/WorkScopeControl";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { buttonVariants } from "@/components/ui/button";
import {
	GITLAB_OPEN_WORK,
	GITLAB_OVERVIEW,
	GITLAB_WORK_LOG,
	NOTHING_OPEN,
	ONLY_WAITING,
	OPEN_WORK,
	OVERVIEW,
	QUIET_OVERVIEW,
	readyOverview,
	WORK_LOG,
	YEAR_OVERVIEW,
} from "@/stories/activity-story-data";
import { atlasReaderId, atlasWeek, atlasPage } from "@/stories/atlas-activity";
import { activityTiles, trendBlocks } from "@/stories/charts";
import { withStandardPage } from "@/stories/decorators";
import {
	NO_CODE_SUMMARY,
	NO_CODE_YEAR,
	noCodeSources,
	overviewOf,
	TOOL_NAMES,
	toolCardNames,
	worldSources,
} from "@/stories/overview-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";
import { overviewWorld, worldOverview } from "@/stories/world-overview";
import { selectPerson } from "@/stories/world/world-api";

import { ActivityProvider } from "@/areas/work/activity/activity-grammar";
import { periodLabel } from "@/areas/work/activity/activity-period";
import { activitySources } from "@/areas/work/activity/activity-source";
import { ActivityToolFilter } from "@/areas/work/activity/ActivityToolFilter";
import type { CopyWorkActionProps } from "@/areas/work/activity/CopyWorkAction";
import { sourceActivityMarkdown } from "@/areas/work/activity/work-log-markdown";
import { ActivityPage } from "./ActivityPage";

const onRetry = fn();
const copy: CopyWorkActionProps = {
	open: false,
	onOpenChange: fn(),
	state: { status: "loading" },
	onCopy: fn(),
};

const readyTimeline = (items = WORK_LOG) => ({
	status: "ready" as const,
	period: { kind: "preset", preset: "90d" } as const,
	workspaceSlug: "acme",
	stale: false,
	items,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
	copy,
});

/** The standard workspace page width (`PageLayout`), shared with Workspace activity. */
// The reader of the story world: the counts of each tool and its calendar are what this one
// person did, and the open work is this person's. Yours makes no read for another block.
const WORLD = overviewWorld();
const READER = WORLD.viewer.personId;
const OWN_COUNTS = worldOverview(WORLD, { personId: READER });
const OWN_OPEN_WORK = selectPerson(WORLD, READER).openWork;
const STANDARD_PAGE_WIDTH = "1152px";

function pageMaxWidth(heading: HTMLElement): string | undefined {
	const page = heading.closest<HTMLElement>(".mx-auto");
	return page === null ? undefined : getComputedStyle(page).maxWidth;
}

const meta = preview.meta({
	// The plays read a list at once. The stories of `LazyActivityLists` show the wait for its code.
	loaders: [loadActivityLists],
	component: ActivityPage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [
		// The route gives the title and the control that switches between the two views.
		(Story) => (
			<PageSectionContext
				value={{
					title: "Work",
					tabs: <WorkScopeControl scope="yours" onScopeChange={fn()} />,
				}}
			>
				<Story />
			</PageSectionContext>
		),
		withStandardPage,
	],
	render: (args) => {
		const { timeline, overview } = args;
		const dialog = timeline.status === "ready" ? timeline.copy : undefined;
		const provider =
			overview.status === "ready"
				? activitySources(overview.overview.repositories.map((row) => row.repository.reference))[0]
						?.provider
				: undefined;
		return (
			<ActivityProvider value={provider}>
				<StatefulPatch
					initial={{ view: args.view, period: args.period, open: dialog?.open ?? false }}
				>
					{({ view, period, open }, update) => {
						const onOpenChange = (next: boolean) => {
							update({ open: next });
							dialog?.onOpenChange(next);
						};
						return (
							<ActivityPage
								{...args}
								view={view}
								onViewChange={(next) => {
									update({ view: next });
									args.onViewChange(next);
								}}
								period={period}
								onPeriodChange={(next) => {
									update({ period: next });
									args.onPeriodChange(next);
								}}
								timeline={
									timeline.status === "ready" && timeline.period !== undefined && dialog
										? {
												...timeline,
												period,
												copy: { ...dialog, open, onOpenChange },
											}
										: timeline
								}
							/>
						);
					}}
				</StatefulPatch>
			</ActivityProvider>
		);
	},
	tags: ["page"],
	args: {
		view: "timeline",
		charts: overviewOf({}),
		groupings: [
			{
				key: "type",
				label: "Type",
				link: <DetailStackLink entry={{ kind: "list", id: "type" }} />,
			},
		],
		rowItemLink: (id) => <DetailStackLink entry={{ kind: "item", id }} />,
		onViewChange: fn(),
		account: { status: "ready" },
		period: { kind: "preset", preset: "90d" },
		onPeriodChange: fn(),
		openWork: { status: "ready", openWork: OPEN_WORK },
		overview: readyOverview(OVERVIEW),
		timeline: readyTimeline(),
	},
	argTypes: { account: { control: false } },
});

export const Default = meta.story({
	play: async ({ args, canvas, canvasElement, userEvent }) => {
		// The standard workspace width, as on the Workspace tab; loading and error states use it too.
		await expect(pageMaxWidth(canvas.getByRole("heading", { level: 1, name: "Work" }))).toBe(
			STANDARD_PAGE_WIDTH,
		);
		await expect(canvas.getByRole("tab", { name: "By item", selected: true })).toBeVisible();
		await expect(canvas.getByText("Your latest activity")).toHaveTextContent("Week of");
		await expect(canvas.getByRole("heading", { name: "Needs your attention" })).toAppearBefore(
			canvas.getByText("Your latest activity"),
		);
		await userEvent.click(canvas.getByRole("tab", { name: "Open work" }));
		await expect(args.onViewChange).toHaveBeenCalledWith("open");
		await expect(canvas.queryByRole("button", { name: "Copy as text" })).toBeNull();
		await expect(canvas.getByRole("heading", { name: "Needs your attention" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Assigned issues" })).toBeVisible();
		await expect(canvas.queryByRole("radio", { name: "All time" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("tab", { name: "Trends" }));
		await expect(canvas.getByRole("heading", { name: "Repositories" })).toBeVisible();
		// The timeline view has no card of the tool: its trends keep the tile and the block of requests.
		await expect(activityTiles(canvasElement)).toHaveLength(4);
		await expect(trendBlocks(canvasElement)).toHaveLength(4);
		await userEvent.click(canvas.getByRole("tab", { name: "By item" }));
		await userEvent.click(canvas.getByRole("radio", { name: "All time" }));
		await expect(args.onPeriodChange).toHaveBeenCalledWith({ kind: "preset", preset: "all" });
		await userEvent.click(canvas.getByRole("button", { name: "Copy as text" }));
		await expect(copy.onOpenChange).toHaveBeenCalledWith(true);
		await userEvent.keyboard("{Escape}");
		await expect(copy.onOpenChange).toHaveBeenLastCalledWith(false);
	},
});

/**
 * While another range loads, the previous range's figures stand in, drained of colour and marked
 * busy — and, after a moment, the range control says so in words too.
 */
export const Updating = meta.story({
	args: { view: "trends", overview: { status: "ready", overview: OVERVIEW, stale: true } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Updating…", undefined, { timeout: 3000 })).toBeVisible();
		await expect(canvas.getByRole("status")).toHaveTextContent("Updating…");
	},
});

/** A first week: nothing open, nothing done, every region saying so in a line. */
export const FirstWeek = meta.story({
	args: {
		openWork: { status: "ready", openWork: NOTHING_OPEN },
		overview: readyOverview(QUIET_OVERVIEW),
		timeline: readyTimeline([]),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("No activity in this period")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Copy as text" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("tab", { name: "Open work" }));
		await expect(canvas.getByText("Nothing needs your attention")).toBeVisible();
	},
});

export const TwelveMonths = meta.story({
	args: {
		period: { kind: "preset", preset: "1y" },
		overview: readyOverview(YEAR_OVERVIEW, "1y"),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: "12 months", checked: true })).toBeVisible();
		await expect(canvas.getByRole("region", { name: "Last 12 months" })).toBeVisible();
		await expect(canvas.getByRole("heading", { level: 2, name: "Last 12 months" })).toHaveClass(
			"sr-only",
		);
	},
});

/** A custom period names its days, and no preset is pressed. */
export const CustomRange = meta.story({
	args: {
		period: { kind: "custom", from: daysBefore(60), to: daysBefore(31) },
	},
	play: async ({ args, canvas }) => {
		await expect(
			canvas.getByRole("button", { name: `${periodLabel(args.period)}, custom period` }),
		).toBeVisible();
		await expect(canvas.getByRole("radio", { name: "30 days" })).toHaveAttribute(
			"aria-checked",
			"false",
		);
	},
});

export const GitLab = meta.story({
	args: {
		view: "trends",
		openWork: { status: "ready", openWork: GITLAB_OPEN_WORK },
		overview: readyOverview(GITLAB_OVERVIEW),
		timeline: readyTimeline(GITLAB_WORK_LOG),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Merge requests/u })).toBeVisible();
		const projects = canvas.getByRole("table", { name: "Projects" });
		await expect(projects).toHaveTextContent("aet/pipelines");
		await expect(projects).toHaveTextContent(String(OVERVIEW.tally.contributions));
		await expect(
			canvas.queryByRole("link", { name: /GitHub|pull requests/iu }),
		).not.toBeInTheDocument();
	},
});

export const OpenWork = meta.story({ args: { view: "open" } });

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Custom period" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** Until the membership says whose activity this is, every region holds its shape. */
export const Loading = meta.story({
	args: {
		account: { status: "loading" },
		openWork: { status: "loading" },
		overview: { status: "loading" },
		timeline: { status: "loading" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Work" })).toBeVisible();
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
		await expect(pageMaxWidth(canvas.getByRole("heading", { level: 1, name: "Work" }))).toBe(
			STANDARD_PAGE_WIDTH,
		);
	},
});

/** Each read of the page fails on its own, and says which part is missing. */
export const ReadsFailed = meta.story({
	args: {
		openWork: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
		overview: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
		timeline: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load activity")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Trends" }));
		await expect(canvas.getByText("We could not load the summary")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Open work" }));
		await expect(canvas.getByText("We could not load open work")).toBeVisible();
		// A failed read is no claim that there is nothing.
		await expect(canvas.queryByText("Nothing needs your attention")).not.toBeInTheDocument();
		await expect(canvas.queryByText("No activity in this period")).not.toBeInTheDocument();
	},
});

export const MembershipFailed = meta.story({
	args: { account: { pending: false, status: "error", error: new Error("Network down"), onRetry } },
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.queryByRole("heading", { name: "Needs your attention" }),
		).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
		// The same width as the loaded page, so a retry does not make the page jump.
		await expect(pageMaxWidth(canvas.getByRole("heading", { level: 1, name: "Work" }))).toBe(
			STANDARD_PAGE_WIDTH,
		);
	},
});

export const NoConnectedAccount = meta.story({
	args: {
		account: {
			status: "none",
			settingsLink: (
				<Link
					to="/settings"
					hash="connected-accounts"
					className={buttonVariants({ variant: "outline" })}
				>
					Connect an account
				</Link>
			),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "No connected account" }),
		).toBeVisible();
		await expect(
			canvas.queryByRole("heading", { name: "Needs your attention" }),
		).not.toBeInTheDocument();
	},
});

export const WithoutSourceControl = meta.story({
	args: {
		account: { status: "none" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No code activity to show")).toBeVisible();
		await expect(canvas.queryByText(/Connect/u)).not.toBeInTheDocument();
	},
});

const sources = activitySources([
	...atlasWeek.items.map(({ work }) => work.reference),
	...atlasWeek.sourceItems.map(({ reference }) => reference),
]);

export const UnlinkedCodeSource = meta.story({
	args: {
		account: { status: "none" },
		toolFilter: (
			<ActivityToolFilter
				choices={sources}
				selected={activitySources(atlasWeek.items.map(({ work }) => work.reference))[0]}
				onChange={fn()}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Tool" })).toBeVisible();
		await expect(canvas.getByText("No code activity to show")).toBeVisible();
	},
});

const atlasCopy = sourceActivityMarkdown(
	{ content: atlasPage },
	{
		title: `Activity, ${periodLabel(atlasWeek.period)}`,
		people: false,
		timeZone: "UTC",
	},
);

/** Maya can copy all five tools in one list. */
export const AllSources = meta.story({
	args: {
		period: atlasWeek.period,
		toolFilter: <ActivityToolFilter choices={sources} onChange={fn()} />,
		overview: { status: "loading" },
		openWork: { status: "ready", openWork: { ...NOTHING_OPEN, viewerId: atlasReaderId } },
		timeline: {
			...readyTimeline(),
			...atlasWeek,
			workspaceSlug: "atlas",
			copy: {
				...copy,
				state: {
					status: "ready",
					copy: atlasCopy,
				},
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("tab", { name: "By item", selected: true })).toBeVisible();
		await expect(canvas.getByRole("combobox", { name: "Tool" })).toHaveTextContent("All tools");
		await expect(canvas.getByRole("button", { name: /custom period/u })).toBeVisible();
		await expect(canvas.getAllByRole("list")).toHaveLength(5);
		await userEvent.click(canvas.getByRole("button", { name: "Copy as text" }));
		await expect(copy.onOpenChange).toHaveBeenCalledWith(true);
		const dialog = await screen.findByRole("dialog", { name: "Copy as text" });
		await expect(dialog).toHaveTextContent("Copy 8 items");
		await expect(dialog).toHaveTextContent("Keep routes offline");
		await expect(dialog).toHaveTextContent("Trail planning");
		await userEvent.keyboard("{Escape}");
		await expect(copy.onOpenChange).toHaveBeenLastCalledWith(false);
		await expectNoPageOverflow();
	},
});

export const WithoutCodeAccount = meta.story({
	args: {
		itemsOnly: true,
		account: { status: "none" },
		period: atlasWeek.period,
		overview: { status: "loading" },
		openWork: { status: "loading" },
		timeline: {
			...readyTimeline([]),
			period: atlasWeek.period,
			workspaceSlug: "atlas",
			sourceItems: atlasWeek.sourceItems,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: /#field-tests/u })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Copy as text" })).toBeVisible();
		await expect(canvas.getByRole("tab", { name: "Trends" })).toBeVisible();
		await expect(canvas.queryByRole("tab", { name: "Open work" })).toBeNull();
	},
});

const day = new Date("2026-03-14T00:00:00Z");
export const TrendsWithoutCode = meta.story({
	args: {
		itemsOnly: true,
		account: { status: "none" },
		view: "trends",
		period: { kind: "preset", preset: "30d" },
		summary: {
			status: "ready",
			summary: {
				current: {
					from: new Date("2026-02-13T00:00:00Z"),
					to: new Date("2026-03-15T00:00:00Z"),
					counts: [
						{ origin: thread.origin, kind: "REPLIED", day, count: 4 },
						{ origin: notes.origin, kind: "REVISED", day, count: 3 },
						{ origin: board.origin, kind: "SUBMITTED", day, count: 1 },
					],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Board submissions")).toBeVisible();
		await expect(await canvas.findByText("Revisions")).toBeVisible();
		await expect(await canvas.findByText("Slack")).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const QuietTools = meta.story({
	args: {
		...TrendsWithoutCode.input.args,
		summary: {
			status: "ready",
			summary: { current: { from: day, to: new Date("2026-03-15T00:00:00Z"), counts: [] } },
		},
	},
});
export const LoadingTools = meta.story({
	args: { ...TrendsWithoutCode.input.args, summary: { status: "loading" } },
});
export const FailedTools = meta.story({
	args: {
		...TrendsWithoutCode.input.args,
		summary: { status: "error", error: new Error("Unavailable"), pending: false, onRetry },
	},
});

/**
 * The page at its own address for the reader of the story world, in a workspace with all five
 * tools: what waits for the reader as a list of its own, each row as its tool draws it, then one
 * card per tool where the reader did something, in the order of the registry, then the rest of
 * the reader's open work by type.
 */
export const Overview = meta.story({
	args: {
		view: "overview",
		period: { kind: "preset", preset: "30d" },
		toolFilter: <ActivityToolFilter choices={worldSources} onChange={fn()} />,
		charts: OWN_COUNTS,
		table: openWorkTableState({ status: "ready", openWork: [OWN_OPEN_WORK] }),
	},
	play: async ({ canvas, canvasElement }) => {
		// The head of the page is the one of the route: "Work" with the switch on "Yours".
		await expect(canvas.getByRole("heading", { level: 1, name: "Work" })).toBeVisible();
		await expect(canvas.getByRole("radio", { name: "Yours" })).toBeChecked();
		const waiting = canvas.getByRole("region", { name: "Needs your attention" });
		await expect(waiting).toAppearBefore(canvas.getByRole("region", { name: "Overview" }));
		await expect(canvas.getByRole("region", { name: "Overview" })).toAppearBefore(
			canvas.getByRole("table", { name: "Work" }),
		);
		// A list of the tools' own rows, not a table. Each row says why it waits, in the words of its tool.
		await expect(within(waiting).queryByRole("table")).toBeNull();
		await expect(within(waiting).getAllByRole("listitem")).toHaveLength(2);
		// The row of a tool loads with the tool.
		const [reason] = await within(waiting).findAllByText("Review requested");
		await expect(reason).toBeVisible();
		// The list is in the order of what waits, not of time: a row has no time of the list.
		await expect(within(waiting).queryByText("Last change")).toBeNull();
		await expect(canvas.queryByText("Nothing needs your attention")).not.toBeInTheDocument();
		// The cards are the reader's own counts: only the tools where the reader did something.
		const cards = toolCardNames(canvasElement);
		await expect(cards[0]).toBe(TOOL_NAMES[0]);
		await expect(cards.length).toBeGreaterThan(1);
		await expect(cards).toEqual(TOOL_NAMES.filter((name) => cards.includes(name)));
		// The table holds the rest, one group per type in the words of the tool.
		const table = within(canvas.getByRole("table", { name: "Work" }));
		await expect(table.getAllByRole("columnheader").map((header) => header.textContent)).toEqual([
			"Type",
			"Last activity",
		]);
		await expect(
			table
				.getAllByRole("button", { expanded: false })
				.map((group) => group.getAttribute("aria-label")),
		).toEqual(["Pull requests", "Issues"]);
	},
});

/** No tool with code: the charts of the other tools, and no table, no account prompt and no code words. */
export const OverviewWithoutCode = meta.story({
	args: {
		view: "overview",
		itemsOnly: true,
		account: { status: "none" },
		toolFilter: <ActivityToolFilter choices={noCodeSources} onChange={fn()} />,
		charts: overviewOf({ summary: NO_CODE_SUMMARY, year: NO_CODE_YEAR }),
	},
	play: async ({ canvas, userEvent }) => {
		// The charts stand behind the cards of the tools.
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		const activity = within(await canvas.findByRole("table", { name: "Activity" }));
		await expect(activity.getByText("Replies")).toBeVisible();
		await expect(activity.getByText("Documents updated")).toBeVisible();
		await expect(canvas.queryByRole("table", { name: "Work" })).not.toBeInTheDocument();
		await expect(canvas.queryByText("No connected account")).not.toBeInTheDocument();
		await expect(canvas.queryByRole("heading", { name: "Trends" })).not.toBeInTheDocument();
	},
});

/** Open work and none of it waits for the reader: the page says so over the charts, and the types follow them. */
export const OverviewNothingWaits = meta.story({
	args: {
		view: "overview",
		table: openWorkTableState({ status: "ready", openWork: [ONLY_WAITING] }),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs your attention")).toBeVisible();
		await expect(canvas.queryByRole("region", { name: "Needs your attention" })).toBeNull();
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
	},
});

/** No open work: one line, and no empty table. */
export const OverviewNoOpenWork = meta.story({
	args: {
		view: "overview",
		table: openWorkTableState({ status: "ready", openWork: [NOTHING_OPEN] }),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs your attention")).toBeVisible();
		await expect(canvas.queryByRole("table", { name: "Work" })).not.toBeInTheDocument();
	},
});

export const OverviewLoading = meta.story({
	args: { view: "overview", overview: { status: "loading" }, table: { status: "loading" } },
	play: async ({ canvas }) => {
		// The list names its loading region one frame after it draws.
		await expect(await canvas.findByText("Loading work…")).toBeVisible();
		await expect(canvas.queryByText("Nothing needs your attention")).not.toBeInTheDocument();
	},
});

export const OverviewFailed = meta.story({
	args: {
		view: "overview",
		table: { status: "error", error: new Error("Network down"), pending: false, onRetry },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load work")).toBeVisible();
		// A failed read is no claim that there is nothing.
		await expect(canvas.queryByText("Nothing needs your attention")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalled();
	},
});

/** A read of the charts failed: the page says so, and the table stays. */
export const OverviewChartsFailed = meta.story({
	args: {
		view: "overview",
		table: openWorkTableState({ status: "ready", openWork: [OPEN_WORK] }),
		chartsError: { error: new Error("Network down"), pending: false, onRetry },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load all charts")).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
	},
});

/** The read cut a list: the page says that the table does not hold all open work. */
export const OverviewCut = meta.story({
	args: {
		view: "overview",
		table: openWorkTableState({ status: "ready", openWork: [OPEN_WORK] }),
		tableCut: true,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Only the most recently updated work is included."),
		).toBeVisible();
	},
});

/**
 * Every chart open. The card and "Activity" count the reader's requests, so the trends have no
 * tile and no block of them.
 */
export const OverviewAllCharts = meta.story({
	args: Overview.input.args,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		const trends = await canvas.findByRole("region", { name: "Trends" });
		await expect(activityTiles(trends)).toEqual(["Reviews", "Comments", "Issues"]);
		await expect(trendBlocks(trends)).toEqual(["Reviews", "Comments", "Issues"]);
	},
});

export const OverviewPhone = meta.story({
	args: Overview.input.args,
	globals: { viewport: { value: "phone390", isRotated: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Needs your attention" })).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
