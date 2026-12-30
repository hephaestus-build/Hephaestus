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
 * The sections of the Work page for the workspace and for the reader's own work, and the first
 * block of a repository, a team or a channel in the drawer. `overview-order.ts` has the order of
 * each view. Every number opens the list that it counts. A section with no data is absent: it has
 * no heading and no empty state. Each tool keeps its own blocks, and no number adds two tools.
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
		placesLink: (query) => link(`places:${query}`),
	},
});

const slot = (text: string) => (
	<p className="rounded-lg border border-dashed p-4 text-sm text-muted-foreground">{text}</p>
);

/**
 * The whole workspace: the people, then "All work" with the pull requests and the merge requests
 * side by side, the places, and "Activity". What waits for the reader is not on this view.
 */
export const Workspace = meta.story({
	args: { people: peopleOf(WORLD) },
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
		).toStrictEqual([expect.stringMatching(/^Since /u), "People", "All work", "Activity"]);
		await expect(canvas.queryByRole("heading", { name: "Needs your attention" })).toBeNull();
		await expect(canvas.getByRole("heading", { name: /^Pull requests/u, level: 3 })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: /^Merge requests/u, level: 3 })).toBeVisible();
		opened.mockClear();
		// The name of a lane opens its requests, and "Show all" every open request of the type.
		const lanes = canvas.getByRole("list", { name: "Open pull requests" });
		await userEvent.click(within(lanes).getByRole("button", { name: "Review requested" }));
		await expect(opened).toHaveBeenLastCalledWith(
			"list:kind=github.pull_request&state=open&waits=review",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Show all pull requests" }));
		await expect(opened).toHaveBeenLastCalledWith("list:kind=github.pull_request&state=open");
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
		await expect(canvas.queryByRole("heading", { name: /^Merge requests/u, level: 3 })).toBeNull();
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
		await expect(canvas.queryByRole("heading", { name: /^Pull requests/u, level: 3 })).toBeNull();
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
		openWork: slot("Pull requests of this repository"),
	},
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
});

/**
 * The reader's own view: what needs them under each tool's own titles, what happened since their
 * last visit, their work from the page, and their activity.
 */
export const Yours = meta.story({
	args: { view: "yours", openWork: slot("Your work"), trends: slot("Your trends") },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Needs your attention" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "All work" })).toBeNull();
		opened.mockClear();
		// The two requests to the reader of the world open the list of them.
		await userEvent.click(canvas.getByRole("button", { name: "Review requests" }));
		await expect(opened).toHaveBeenCalledWith(
			"list:kind=github.pull_request&waits=review&waitsFor=me",
		);
	},
});

/** Nothing is asked of the reader: the section stays, with one line. */
export const YoursWithNothingAsked = meta.story({
	args: {
		view: "yours",
		state: { status: "ready", overview: { ...worldOverview(WORLD), attention: [] } },
		openWork: slot("Your work"),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs your attention")).toBeVisible();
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
