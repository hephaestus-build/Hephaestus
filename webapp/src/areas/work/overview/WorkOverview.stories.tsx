import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { InlineLink } from "@/components/ui/inline-link";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, STORY_NOW } from "@/stories/story-clock";
import { overviewWorld, worldOverview } from "@/stories/world-overview";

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
	placeLink: (key: string) => link(`place:${key}`),
	personLink: (key: string) => link(`person:${key}`),
	itemLink: (id: string, at?: string) => link(at === undefined ? `item:${id}` : `item:${id}@${at}`),
	chartLink: (chart: string) => link(`chart:${chart}`),
};

// The story world with the amounts and the extremes of real work, on the story clock.
const WORLD = overviewWorld();
/** The busiest repository: most of the open pull requests, and the huge one. */
const REPOSITORY = "gh:a/tidewater";

/**
 * The Overview of the Work page, over its table: charts in a fixed order. The first two that the
 * connected tools supply stand open side by side, and "Show all charts" opens every other one in
 * place. Every number and mark opens the work that it counts. A chart with no data is absent: it
 * has no heading and no empty state. No number adds two tools.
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
		placesLink: (query) => link(`places:${query}`),
	},
});

const slot = (text: string) => (
	<p className="rounded-lg border border-dashed p-4 text-sm text-muted-foreground">{text}</p>
);

/**
 * The whole workspace, with tools that supply states: "Open work" with the pull requests and the
 * merge requests by status, and "Activity" beside it. The other charts are closed.
 */
export const Workspace = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Overview", level: 2 })).toBeVisible();
		await expect(
			canvas.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent),
		).toStrictEqual(["Open work", "Activity"]);
		await expect(canvas.getByRole("heading", { name: /^Pull requests/u, level: 4 })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: /^Merge requests/u, level: 4 })).toBeVisible();
		opened.mockClear();
		// The name of a lane opens its requests, and "Show all" every open request of the type.
		const lanes = canvas.getByRole("list", { name: "Open pull requests" });
		await userEvent.click(within(lanes).getByRole("button", { name: "Review requested" }));
		await expect(opened).toHaveBeenLastCalledWith(
			"list:kind=github.pull_request&state=open&waits=review",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Show all pull requests" }));
		await expect(opened).toHaveBeenLastCalledWith("list:kind=github.pull_request&state=open");
		// The heading of a chart opens its detail.
		await userEvent.click(canvas.getByRole("button", { name: "Activity" }));
		await expect(opened).toHaveBeenLastCalledWith("chart:measures");
	},
});

/** "Show all charts" opens the places, the time to merge, the calendar, the code reviews, the new contributors and the trends of the page. */
export const AllCharts = meta.story({
	args: { trends: slot("Trends of the page") },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("heading", { name: "Time to merge" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		await expect(await canvas.findByRole("heading", { name: "Time to merge" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Code reviews" })).toBeVisible();
		await expect(canvas.getByText("Trends of the page")).toBeVisible();
	},
});

const NO_CODE = new Set(["SLACK", "OUTLINE"]);
const {
	openWork: _,
	flows: __,
	reviewing: ___,
	newcomers: ____,
	...everyTool
} = worldOverview(WORLD);

/**
 * A workspace with Slack and Outline and no code: no tool supplies states or steps, so "Activity"
 * and the channels and collections stand open, and no chart of requests is there.
 */
export const SlackAndOutlineOnly = meta.story({
	args: {
		state: {
			status: "ready",
			overview: {
				...everyTool,
				measures: everyTool.measures?.filter(({ provider }) => NO_CODE.has(provider)),
				places: everyTool.places?.filter(({ provider }) => NO_CODE.has(provider)),
				years:
					everyTool.years === undefined
						? undefined
						: { tools: everyTool.years.tools.filter(({ provider }) => NO_CODE.has(provider)) },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent),
		).toStrictEqual(["Activity"]);
		await expect(canvas.getByRole("tab", { name: /Channels/u })).toBeVisible();
		await expect(canvas.getByRole("tab", { name: /Collections/u })).toBeVisible();
		for (const absent of ["Open work", "Time to merge", "Code reviews"]) {
			await expect(canvas.queryByRole("heading", { name: absent })).toBeNull();
		}
		await expect(canvas.queryByText(/pull request|merge request/iu)).toBeNull();
	},
});

export const WorkspacePhone = meta.story({
	args: { charts: { open: true, onOpenChange: fn() } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

/** One repository: one tool. */
export const Repository = meta.story({
	args: { state: { status: "ready", overview: worldOverview(WORLD, { placeId: REPOSITORY }) } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: /^Merge requests/u, level: 4 })).toBeNull();
		await expect(canvas.getByRole("heading", { name: /^Pull requests/u, level: 4 })).toBeVisible();
	},
});

/** A Slack channel: no requests and no reviews. Its messages are its one count, so "Activity" stands alone. */
export const Channel = meta.story({
	args: { state: { status: "ready", overview: worldOverview(WORLD, { placeId: "sl:dev-core" }) } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: /^Pull requests/u, level: 4 })).toBeNull();
		await expect(canvas.getByRole("heading", { name: "Activity" })).toBeVisible();
		await expect(canvas.getByText("Messages")).toBeVisible();
	},
});

/** Eight times the work and eighty people: the lanes change from dots to columns, and the counts reach four digits. */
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
