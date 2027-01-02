import { Link } from "@tanstack/react-router";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	NO_CODE_MEASURES,
	NO_CODE_YEAR,
	overviewOf,
	TOOL_NAMES,
	toolCardNames,
	worldTools,
} from "@/app/overview-example";
import { attentionExample, tableExample } from "@/app/work-groups-example";
import { overviewWorld, worldOverview } from "@/app/world-overview-example";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { LineTabsLink, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { buttonVariants } from "@/components/ui/button";
import { WorkCharts } from "@/modules/context/queries/overview/WorkCharts";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";

import { NoCodeAccount } from "./NoCodeAccount";
import { WorkPage } from "./WorkPage";

const WORLD = overviewWorld();
const listLink = (query: string) => <DetailStackLink entry={{ kind: "list", id: query }} />;
const workspaceCharts = <WorkCharts overview={worldOverview(WORLD)} listLink={listLink} />;

/**
 * The Work page: one bar with the tool and the period, what the work adds up to, then the work
 * itself. A tool with its own page, such as Outline, puts its filters, numbers and list in the
 * same parts.
 */
const meta = preview.meta({
	component: WorkPage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	decorators: [
		// The route gives the title and the tabs that switch between the two views.
		(Story, { args }) => (
			<PageSectionContext
				value={{
					title: "Work",
					tabs: (
						<LineTabsRail
							render={<nav aria-label="Work" />}
							className="justify-start gap-x-4 gap-y-1"
						>
							{(["Yours", "Workspace"] as const).map((tab) => (
								<LineTabsLink
									key={tab}
									render={
										<a
											href={`?view=${tab.toLowerCase()}`}
											aria-current={
												(args.headingId === "your-work-heading") === (tab === "Yours")
													? "page"
													: undefined
											}
										/>
									}
								>
									{tab}
								</LineTabsLink>
							))}
						</LineTabsRail>
					),
				}}
			>
				<Story />
			</PageSectionContext>
		),
		withStandardPage,
	],
	tags: ["page"],
	args: {
		title: "Workspace activity",
		headingId: "workspace-activity-heading",
		tool: { tools: worldTools, onChange: fn() },
		period: { kind: "preset", preset: "30d" },
		onPeriodChange: fn(),
		insights: workspaceCharts,
		list: tableExample,
	},
	argTypes: { insights: { control: false }, list: { control: false }, filters: { control: false } },
	render: (args) => (
		<StatefulPatch initial={{ period: args.period }}>
			{({ period }, update) => (
				<WorkPage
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
});

/** The first section starts under the fade of the bar: nothing of the bar lies on its title. */
async function expectBarAboveTheSections(canvasElement: HTMLElement) {
	const bar = canvasElement.querySelector<HTMLElement>("[data-slot=sticky-bar]");
	if (!bar) {
		throw new Error("The page has no bar");
	}
	const fade = Number.parseFloat(getComputedStyle(bar, "::after").height);
	await expect(fade).toBeGreaterThan(0);
	await expect(
		canvasElement.querySelector("h2")?.getBoundingClientRect().top,
	).toBeGreaterThanOrEqual(bar.getBoundingClientRect().bottom + fade);
}

/** The work of a workspace with all five tools: a card for each tool, then the work in groups. */
export const Workspace = meta.story({
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Work" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Workspace" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expectBarAboveTheSections(canvasElement);
		await expect(canvas.getByRole("combobox", { name: "Tool" })).toHaveTextContent("All tools");
		const cards = toolCardNames(canvasElement);
		await expect(cards.length).toBeGreaterThan(3);
		await expect(cards).toEqual(TOOL_NAMES.filter((name) => cards.includes(name)));
		await expect(canvas.getByRole("heading", { name: "Overview" })).toAppearBefore(
			canvas.getByRole("table", { name: "Work" }),
		);
		// The page says once what a day is, and no chart says it again.
		await expect(canvas.getAllByText("Days are in UTC.")).toHaveLength(1);
		await expect(canvas.queryByText(/UTC (?:day|week|month)s/u)).toBeNull();
	},
});

/**
 * The same page for the reader of the story world: what waits for the reader, a card for each tool
 * where the reader did something, then the reader's work.
 */
export const Yours = meta.story({
	args: {
		title: "Your activity",
		headingId: "your-work-heading",
		insights: (
			<>
				{attentionExample}
				<WorkCharts
					overview={worldOverview(WORLD, { personId: WORLD.viewer.personId })}
					listLink={listLink}
				/>
			</>
		),
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("link", { name: "Yours" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		const overview = canvas.getByRole("region", { name: "Overview" });
		await expect(canvas.getByRole("region", { name: "Needs your attention" })).toAppearBefore(
			overview,
		);
		await expect(overview).toAppearBefore(canvas.getByRole("table", { name: "Work" }));
		await expect(toolCardNames(canvasElement).length).toBeGreaterThan(1);
	},
});

/** The reader has no account in the tools with code, and can connect one. */
export const NoConnectedAccount = meta.story({
	args: {
		...Yours.input.args,
		insights: undefined,
		list: (
			<NoCodeAccount
				settingsLink={
					<Link
						to="/settings"
						hash="connected-accounts"
						className={buttonVariants({ variant: "outline" })}
					>
						Connect an account
					</Link>
				}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "No linked account" }),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Connect an account" })).toBeVisible();
	},
});

/** The workspace has no tool with code, so there is no account to connect. */
export const NoCodeActivity = meta.story({
	args: { ...Yours.input.args, insights: undefined, list: <NoCodeAccount /> },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No code activity to show")).toBeVisible();
		await expect(canvas.queryByText(/Connect/u)).not.toBeInTheDocument();
	},
});

/** Slack and Outline without a tool with code: what each counted, in its own words. */
export const WithoutCode = meta.story({
	args: {
		insights: (
			<WorkCharts
				overview={overviewOf({ measures: NO_CODE_MEASURES, years: NO_CODE_YEAR })}
				listLink={listLink}
			/>
		),
	},
	play: async ({ canvas, userEvent }) => {
		// The charts stand behind the cards of the tools.
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		const activity = within(await canvas.findByRole("table", { name: "Activity" }));
		await expect(activity.getByText("Threads with new messages")).toBeVisible();
		await expect(activity.getByText("Revised documents")).toBeVisible();
	},
});

/** Nothing counted in the period: no charts of nothing, and the list stays. */
export const Empty = meta.story({
	args: { insights: <WorkCharts overview={overviewOf({})} /> },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Overview" })).not.toBeInTheDocument();
	},
});

const onRetry = fn();

/** A read of the charts failed. The page says that some are missing, and the list stays. */
export const ChartsFailed = meta.story({
	args: {
		insights: (
			<WorkCharts
				overview={overviewOf({})}
				failure={{ error: new Error("Network down"), pending: false, onRetry }}
			/>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load all charts")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
	},
});

export const Phone = meta.story({
	args: Yours.input.args,
	globals: { viewport: { value: "phone390", isRotated: false } },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
		await expectBarAboveTheSections(canvasElement);
		await expectNoPageOverflow();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Custom period" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
