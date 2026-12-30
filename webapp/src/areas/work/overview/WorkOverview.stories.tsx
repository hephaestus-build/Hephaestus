import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { workspacePeopleState } from "@/areas/work/activity/workspace-people";
import { WorkspacePeopleList } from "@/areas/work/activity/WorkspacePeopleTable";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { InlineLink } from "@/components/ui/inline-link";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, STORY_NOW } from "@/stories/story-clock";
import { overviewWorld, worldOverview } from "@/stories/world-overview";
import { activityPeople } from "@/stories/world/world-api";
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

/** The smallest repository of the world: two people and two automated accounts. */
const SMALL_REPOSITORY = "gh:b/tide-predict-experiments";

/** The people table of the Work page, for the workspace or for one repository or team. */
const peopleOf = (world: World, placeId?: string) => (
	<WorkspacePeopleList
		state={workspacePeopleState({
			status: "ready",
			people: activityPeople(world, { placeId }),
			stale: false,
		})}
		allPeopleLink={<a href="#people" />}
	/>
);

/**
 * The first tab of the Work page, and the first block of a repository, a team or a channel in the
 * drawer. It answers what waits, where problems gather, how long a merge takes and who is new,
 * and every number opens the list it counts. A block with no data is absent: it has no heading
 * and no empty state. Each tool keeps its own blocks, and no number adds two tools.
 *
 * Every story but the states reads the story world, so each block shows amounts in the shape of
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
		// One lane per tool, and one list of all of them.
		const waiting = canvas.getByRole("list", { name: "Waiting for review" });
		await expect(within(waiting).getByText("Pull requests")).toBeVisible();
		await expect(within(waiting).getByText("Merge requests")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Show all waiting for review" }));
		await expect(opened).toHaveBeenLastCalledWith(
			"list:kind=scm.pull_request&state=open&waits=review",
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

/** The smallest repository of the world: two people, so two rows in the table. */
export const TwoPeople = meta.story({
	args: {
		state: { status: "ready", overview: worldOverview(WORLD, { placeId: SMALL_REPOSITORY }) },
		people: peopleOf(WORLD, SMALL_REPOSITORY),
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

/** Eight times the work and eighty people: the lanes change from dots to columns, and the counts reach four digits. */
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
		view: "level",
		openWork: (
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

/** The reader's own view: what needs them, their open work from the page, the year and the trends. */
export const Yours = meta.story({
	args: {
		view: "yours",
		openWork: (
			<p className="rounded-lg border border-dashed p-4 text-sm text-muted-foreground">
				Your open work
			</p>
		),
		trends: (
			<p className="rounded-lg border border-dashed p-4 text-sm text-muted-foreground">
				Your trends
			</p>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Review requests" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: /^Open pull requests/u })).toBeNull();
	},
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
