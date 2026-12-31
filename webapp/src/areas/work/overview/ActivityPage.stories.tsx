import { Link } from "@tanstack/react-router";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkScopeControl } from "@/areas/work/WorkScopeControl";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { buttonVariants } from "@/components/ui/button";
import { OVERVIEW, readyOverview } from "@/stories/activity-story-data";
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
import { attentionExample, tableExample } from "@/stories/work-groups";
import { overviewWorld, worldOverview } from "@/stories/world-overview";

import { ActivityToolFilter } from "@/areas/work/activity/ActivityToolFilter";
import { ActivityPage } from "./ActivityPage";

const onRetry = fn();
// The reader of the story world: the counts of each tool and its calendar are what this one
// person did, and the open work is this person's. Yours makes no read for another block.
const WORLD = overviewWorld();
const READER = WORLD.viewer.personId;
const OWN_COUNTS = worldOverview(WORLD, { personId: READER });
/** The standard workspace page width (`PageLayout`), shared with Workspace activity. */
const STANDARD_PAGE_WIDTH = "1152px";

function pageMaxWidth(heading: HTMLElement): string | undefined {
	const page = heading.closest<HTMLElement>(".mx-auto");
	return page === null ? undefined : getComputedStyle(page).maxWidth;
}

const meta = preview.meta({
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
	render: (args) => (
		<StatefulPatch initial={{ period: args.period }}>
			{({ period }, update) => (
				<ActivityPage
					{...args}
					period={period}
					onPeriodChange={(next) => {
						update({ period: next });
						args.onPeriodChange(next);
					}}
				/>
			)}
		</StatefulPatch>
	),
	tags: ["page"],
	args: {
		account: { status: "ready" },
		period: { kind: "preset", preset: "30d" },
		onPeriodChange: fn(),
		toolFilter: <ActivityToolFilter choices={worldSources} onChange={fn()} />,
		charts: OWN_COUNTS,
		attention: attentionExample,
		table: tableExample,
		overview: readyOverview(OVERVIEW),
	},
	argTypes: { account: { control: false } },
});

/**
 * The page at its own address for the reader of the story world, in a workspace with all five
 * tools: what waits for the reader, then one card per tool where the reader did something, in the
 * order of the registry, then the reader's work by type.
 */
export const Default = meta.story({
	play: async ({ canvas, canvasElement }) => {
		// The head of the page is the one of the route: "Work" with the switch on "Yours".
		await expect(canvas.getByRole("heading", { level: 1, name: "Work" })).toBeVisible();
		await expect(canvas.getByRole("radio", { name: "Yours" })).toBeChecked();
		const waiting = canvas.getByRole("region", { name: "Needs your attention" });
		await expect(waiting).toAppearBefore(canvas.getByRole("region", { name: "Overview" }));
		await expect(canvas.getByRole("region", { name: "Overview" })).toAppearBefore(
			canvas.getByRole("table", { name: "Work" }),
		);
		// The cards are the reader's own counts: only the tools where the reader did something.
		const cards = toolCardNames(canvasElement);
		await expect(cards[0]).toBe(TOOL_NAMES[0]);
		await expect(cards.length).toBeGreaterThan(1);
		await expect(cards).toEqual(TOOL_NAMES.filter((name) => cards.includes(name)));
	},
});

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
		charts: overviewOf({}),
		attention: undefined,
		table: undefined,
		overview: { status: "loading" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Work" })).toBeVisible();
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
		await expect(pageMaxWidth(canvas.getByRole("heading", { level: 1, name: "Work" }))).toBe(
			STANDARD_PAGE_WIDTH,
		);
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

export const UnlinkedCodeSource = meta.story({
	args: {
		account: { status: "none" },
		toolFilter: (
			<ActivityToolFilter choices={worldSources} selected={worldSources[0]} onChange={fn()} />
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Tool" })).toBeVisible();
		await expect(canvas.getByText("No code activity to show")).toBeVisible();
	},
});

/** No tool with code: the charts of the other tools, and no table, no account prompt and no code words. */
export const WithoutCode = meta.story({
	args: {
		itemsOnly: true,
		account: { status: "none" },
		toolFilter: <ActivityToolFilter choices={noCodeSources} onChange={fn()} />,
		table: undefined,
		charts: overviewOf({ summary: NO_CODE_SUMMARY, years: NO_CODE_YEAR }),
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

/** A read of the charts failed: the page says so, and the table stays. */
export const ChartsFailed = meta.story({
	args: {
		chartsError: { error: new Error("Network down"), pending: false, onRetry },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load all charts")).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
	},
});

/**
 * Every chart open. The card and "Activity" count the reader's requests, so the trends have no
 * tile and no block of them.
 */
export const AllCharts = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		const trends = await canvas.findByRole("region", { name: "Trends" });
		await expect(activityTiles(trends)).toEqual(["Reviews", "Comments", "Issues"]);
		await expect(trendBlocks(trends)).toEqual(["Reviews", "Comments", "Issues"]);
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390", isRotated: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Needs your attention" })).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
