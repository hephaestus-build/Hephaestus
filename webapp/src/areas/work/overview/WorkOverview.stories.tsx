import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspacePeopleList, workspaceLinks } from "@/areas/work/activity/WorkspacePeopleTable";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { InlineLink } from "@/components/ui/inline-link";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, STORY_NOW } from "@/stories/story-clock";
import { worldPeople } from "@/stories/work-people";
import { overviewWorld, worldOverview } from "@/stories/world-overview";
import type { World } from "@/stories/world/world-model";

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
};

// The story world with the amounts and the extremes of real work, on the story clock.
const WORLD = overviewWorld();
/** The busiest repository: most of the open pull requests, the huge one, six releases. */
const REPOSITORY = "gh:a/tidewater";

/** The people table of the Work page, for the workspace or for one repository or team. */
const peopleOf = (world: World, placeId?: string) => (
	<WorkspacePeopleList
		{...workspaceLinks}
		state={{ status: "ready", ...worldPeople(world, placeId) }}
		allPeopleLink={<a href="#people" />}
	/>
);

/**
 * The overview of a workspace, a repository, a team or a channel. Every story but the states
 * reads the story world, so each block shows amounts in the shape of real work: five tools, 26
 * weeks, requests that are open for a day and for a year.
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
		problemsLink: (query) => link(`problems:${query}`),
		placesLink: (query) => link(`places:${query}`),
	},
});

/** The whole workspace: two tools with requests, so two blocks of open work and two times to merge. */
export const Workspace = meta.story({
	args: { people: peopleOf(WORLD) },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: /^Open pull requests/u })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: /^Open merge requests/u })).toBeVisible();
		opened.mockClear();
		// The two requests to the reader of the world open the list of them.
		await userEvent.click(canvas.getByRole("button", { name: "Review requests" }));
		await expect(opened).toHaveBeenCalledWith(
			"list:kind=github.pull_request&waits=review&waitsFor=me",
		);
	},
});

export const WorkspacePhone = meta.story({
	args: { people: peopleOf(WORLD) },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const WorkspaceDark = meta.story({
	args: { people: peopleOf(WORLD) },
	globals: { theme: "dark" },
});

/** One repository: one tool, and what is merged since its last release. */
export const Repository = meta.story({
	args: {
		state: { status: "ready", overview: worldOverview(WORLD, { placeId: REPOSITORY }) },
		people: peopleOf(WORLD, REPOSITORY),
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: /^Open merge requests/u })).toBeNull();
		await expect(canvas.getByText(/merged since v/u)).toBeVisible();
	},
});

/** The team that a lead reads before the weekly meeting: the repositories that it reaches. */
export const WeeklyTeam = meta.story({
	args: {
		state: {
			status: "ready",
			overview: worldOverview(WORLD, { placeId: WORLD.picks.weeklyTeam }),
		},
		people: peopleOf(WORLD, WORLD.picks.weeklyTeam),
	},
	play: async ({ canvas, userEvent }) => {
		opened.mockClear();
		// A query of a team carries the team, so its list is the list of the team.
		await userEvent.click(canvas.getByRole("button", { name: "Review requests" }));
		await expect(opened).toHaveBeenCalledWith(
			`list:kind=github.pull_request&waits=review&waitsFor=me&place=${WORLD.picks.weeklyTeam}`,
		);
	},
});

/** The project of a course team that merged nothing in the period: no time to merge, a failed pipeline. */
export const QuietTeam = meta.story({
	args: {
		state: {
			status: "ready",
			overview: worldOverview(WORLD, { placeId: WORLD.picks.quietTeam }),
		},
	},
	play: async ({ canvas }) => {
		// GitLab keeps its own words.
		await expect(canvas.getByRole("heading", { name: /^Open merge requests/u })).toBeVisible();
		await expect(canvas.getAllByText("Pipeline failed").length).toBeGreaterThan(0);
	},
});

/** A Slack channel: no requests, no reviews, no releases. Its messages are its one count. */
export const Channel = meta.story({
	args: { state: { status: "ready", overview: worldOverview(WORLD, { placeId: "sl:dev-core" }) } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: /^Open pull requests/u })).toBeNull();
		await expect(canvas.getByText("Messages")).toBeVisible();
	},
});

/** Eight times the work: the lanes change from dots to columns, and the counts reach four digits. */
export const LargeWorkspace = meta.story({
	// The large world takes most of a second to build, so only this story builds it.
	render: (args) => {
		const world = overviewWorld("large");
		return (
			<WorkOverview
				{...args}
				state={{ status: "ready", overview: worldOverview(world) }}
				people={peopleOf(world)}
			/>
		);
	},
});

/** The first block of a repository in the drawer stack: what is open and how long a merge takes. */
export const InALevel = meta.story({
	args: {
		state: { status: "ready", overview: worldOverview(WORLD, { placeId: REPOSITORY }) },
		density: "level",
		children: (
			<p className="rounded-lg border border-dashed p-4 text-sm text-muted-foreground">
				Pull requests of this repository
			</p>
		),
	},
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
});

/** A workspace with no work yet: the period, and no block. */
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
		await expect(canvas.getByText("Last 30 days")).toBeVisible();
		await expect(canvas.queryByRole("heading", { level: 2 })).toBeNull();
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
