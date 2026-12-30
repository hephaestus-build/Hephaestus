import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { loadActivityLists } from "@/areas/work/activity/activity-lists";

import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import {
	AUTOMATION,
	elodie,
	gitLabMergeRequest,
	gitLabUser,
	LARGE_PEOPLE,
	lastWorkOn,
	longTitlePullRequest,
	PEOPLE,
	peopleOf,
	pipelinesProject,
	readyPeople,
	REPOSITORIES,
	TEAMS,
	WORKSPACE_WORK_LOG,
} from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { merge, pull } from "@/stories/integrations/examples";
import { settledPopup } from "@/stories/overlay";
import {
	CHAT,
	CHAT_SUMMARY,
	CHAT_YEAR,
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
import { daysBefore, hoursBefore } from "@/stories/story-clock";
import { overviewWorld, worldOverview } from "@/stories/world-overview";

import { ActivityProvider } from "@/areas/work/activity/activity-grammar";
import { activitySources } from "@/areas/work/activity/activity-source";
import { ActivityToolFilter } from "@/areas/work/activity/ActivityToolFilter";
import type { CopyWorkActionProps } from "@/areas/work/activity/CopyWorkAction";
import { WorkScopeControl } from "@/areas/work/WorkScopeControl";
import { WorkspaceActivityPage } from "./WorkspaceActivityPage";

const copy: CopyWorkActionProps = {
	open: false,
	onOpenChange: fn(),
	state: { status: "loading" },
	onCopy: fn(),
};

const NORMAL_PEOPLE = peopleOf(PEOPLE, { automation: AUTOMATION });
/** The read by connection of a workspace with two code tools: each has its own people and words. */
const CODE_GROUPS = [
	{ source: pull, people: NORMAL_PEOPLE },
	{
		source: merge,
		people: {
			...peopleOf(
				LARGE_PEOPLE.slice(0, 2).map((row) => ({
					...row,
					person: gitLabUser(row.person),
					lastWork: lastWorkOn(gitLabMergeRequest, hoursBefore(3)),
				})),
			),
			repositories: [
				{ id: pipelinesProject.id, key: "aet/pipelines", reference: pipelinesProject.reference },
			],
			teams: [],
		},
	},
];
const codeSources = activitySources(REPOSITORIES.map((repository) => repository.reference));
const chatSource = activitySources([
	...REPOSITORIES.map((repository) => repository.reference),
	{
		availability: "AVAILABLE",
		kind: "tool",
		noun: { one: "tool", many: "tools" },
		origin: CHAT,
		url: "https://acme.slack.com",
	},
]);

const meta = preview.meta({
	// The plays read a list at once. The stories of `LazyActivityLists` show the wait for its code.
	loaders: [loadActivityLists],
	component: WorkspaceActivityPage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	decorators: [
		// The route gives the title and the control that switches between the two views.
		(Story) => (
			<PageSectionContext
				value={{
					title: "Work",
					tabs: <WorkScopeControl scope="workspace" onScopeChange={fn()} />,
				}}
			>
				<Story />
			</PageSectionContext>
		),
		withStandardPage,
	],
	tags: ["page"],
	args: {
		headingId: "workspace-activity-heading",
		view: "overview",
		groupings: [
			{
				key: "person",
				label: "Person",
				link: <DetailStackLink entry={{ kind: "list", id: "person" }} />,
			},
		],
		rowPersonLink: (row) => (
			<DetailStackLink entry={{ kind: "person", id: row.account.person.login }} />
		),
		rowItemLink: (id) => <DetailStackLink entry={{ kind: "item", id }} />,
		period: { kind: "preset", preset: "90d" },
		onPeriodChange: fn(),
		team: undefined,
		onTeamChange: fn(),
		repo: [],
		onRepoChange: fn(),
		byName: false,
		onByNameChange: fn(),
		people: readyPeople(NORMAL_PEOPLE),
		overview: overviewOf({
			people: NORMAL_PEOPLE,
			summary: CHAT_SUMMARY,
			year: CHAT_YEAR,
		}),
		listLink: (query) => <DetailStackLink entry={{ kind: "list", id: query }} />,
		personLink: (key) => <DetailStackLink entry={{ kind: "person", id: key }} />,
		toolFilter: <ActivityToolFilter choices={chatSource} onChange={fn()} />,
		// All tools are chosen, so the bar has no filter of one tool.
		facets: { teams: TEAMS, repositories: [] },
		timeline: {
			status: "ready",
			stale: false,
			period: { kind: "preset", preset: "90d" },
			workspaceSlug: "acme",
			items: WORKSPACE_WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
			copy,
		},
	},
	argTypes: {
		toolFilter: { control: false },
		overview: { control: false },
		listLink: { control: false },
		rowPersonLink: { control: false },
		rowItemLink: { control: false },
		personLink: { control: false },
		placeLink: { control: false },
		itemLink: { control: false },
		placesLink: { control: false },
	},
	render: (args, { id }) => (
		<StatefulPatch
			initial={{
				team: args.team,
				repo: args.repo,
				period: args.period,
				byName: args.byName,
			}}
		>
			{(filters, update) => (
				<ActivityProvider value="GITHUB">
					<WorkspaceActivityPage
						{...args}
						{...filters}
						headingId={id}
						onTeamChange={(team) => {
							update({ team });
							args.onTeamChange(team);
						}}
						onRepoChange={(repo) => {
							update({ repo });
							args.onRepoChange(repo);
						}}
						onPeriodChange={(period) => {
							update({ period });
							args.onPeriodChange(period);
						}}
						onByNameChange={(byName) => {
							update({ byName });
							args.onByNameChange(byName);
						}}
					/>
				</ActivityProvider>
			)}
		</StatefulPatch>
	),
});

/**
 * The filters of the bar have one height, and the first section starts under the fade of the
 * bar: nothing of the bar lies on its title. The period has its own control, which is a select
 * of the default height on a narrow page.
 */
async function expectOneBarAboveTheSections(canvasElement: HTMLElement) {
	const bar = canvasElement.querySelector<HTMLElement>("[data-slot=sticky-bar]");
	if (!bar) {
		throw new Error("The page has no bar");
	}
	const filters = bar.querySelector<HTMLElement>("[data-slot=work-filters]");
	if (!filters) {
		throw new Error("The bar has no filters");
	}
	const heights = within(filters)
		.getAllByRole("combobox")
		.map((control) => control.getBoundingClientRect().height);
	await expect(heights.length).toBeGreaterThan(1);
	await expect(new Set(heights).size).toBe(1);
	const fade = Number.parseFloat(getComputedStyle(bar, "::after").height);
	await expect(fade).toBeGreaterThan(0);
	const title = canvasElement.querySelector("h2");
	await expect(title?.getBoundingClientRect().top).toBeGreaterThanOrEqual(
		bar.getBoundingClientRect().bottom + fade,
	);
}

const FIVE_TOOLS = {
	period: { kind: "preset", preset: "30d" },
	overview: worldOverview(overviewWorld()),
	toolFilter: <ActivityToolFilter choices={worldSources} onChange={fn()} />,
	groups: { status: "ready", groups: CODE_GROUPS },
} as const;

/**
 * The page from top to bottom in a workspace with all five tools: the filters and the period, one
 * card per tool in the order of the registry, then one table of the people with their latest
 * work. Automation is a count under the table. The other charts stay closed.
 */
export const Default = meta.story({
	args: FIVE_TOOLS,
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Work" })).toBeVisible();
		await expectOneBarAboveTheSections(canvasElement);
		await expect(canvas.getByRole("combobox", { name: "Tool" })).toHaveTextContent("All tools");
		await expect(canvas.queryByRole("combobox", { name: "Repository" })).toBeNull();
		// A code tool has its card, and the first card is the first tool of the registry.
		const cards = toolCardNames(canvasElement);
		await expect(cards.length).toBeGreaterThan(3);
		await expect(cards).toEqual(TOOL_NAMES.filter((name) => cards.includes(name)));
		const people = canvas.getByRole("table", { name: "Work" });
		await expect(within(people).getByText("Bob Brenner")).toBeVisible();
		await expect(within(people).queryByText("dependabot[bot]")).toBeNull();
		await expect(canvas.getByText("Automation · 2")).toBeVisible();
		// The people stand under the overview, and the trends open with the other charts.
		await expect(
			canvas.getByRole("heading", { name: "Overview" }).compareDocumentPosition(people),
		).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await expect(canvas.queryByRole("heading", { name: "Trends" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Show all charts" })).toBeVisible();
	},
});

/**
 * The same page with every chart open. The trends of each code tool stand under the name of that
 * tool, in its own words.
 */
export const AllCharts = meta.story({
	args: FIVE_TOOLS,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		const trends = within(await canvas.findByRole("region", { name: "Trends" }));
		const first = within(trends.getByRole("region", { name: "GitHub" }));
		await expect(first.getAllByText("Pull requests").length).toBeGreaterThan(0);
		const second = within(trends.getByRole("region", { name: "GitLab" }));
		await expect(second.getAllByText("Merge requests").length).toBeGreaterThan(0);
		await expect(second.queryByText("Pull requests")).toBeNull();
		const activity = within(canvas.getByRole("table", { name: "Activity" }));
		await expect(activity.getByRole("columnheader", { name: "Last 30 days" })).toBeVisible();
		await expect(activity.getByRole("columnheader", { name: "Previous 30 days" })).toBeVisible();
		await expect(activity.getByText("Messages")).toBeVisible();
	},
});

/**
 * One tool is chosen: the bar has the filter of that tool, under the tool's own word, and the
 * overview has the card of that tool only.
 */
export const OneTool = meta.story({
	args: {
		toolFilter: (
			<ActivityToolFilter choices={chatSource} selected={codeSources[0]} onChange={fn()} />
		),
		facets: { teams: TEAMS, repositories: REPOSITORIES },
		overview: overviewOf({
			people: NORMAL_PEOPLE,
			sources: codeSources.slice(0, 1).map(({ provider }) => ({ provider, people: NORMAL_PEOPLE })),
		}),
	},
	play: async ({ canvas, canvasElement }) => {
		await expectOneBarAboveTheSections(canvasElement);
		await expect(canvas.getByRole("combobox", { name: "Tool" })).not.toHaveTextContent("All tools");
		await expect(canvas.getByRole("combobox", { name: "Repository" })).toBeVisible();
		await expect(toolCardNames(canvasElement)).toEqual(TOOL_NAMES.slice(0, 1));
	},
});

/** One tool with every chart open: its trends stand under its name. */
export const OneToolAllCharts = meta.story({
	args: OneTool.input.args,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		const trends = within(await canvas.findByRole("region", { name: "Trends" }));
		await expect(trends.getByText(TOOL_NAMES[0] ?? "")).toBeVisible();
		await expect(trends.getAllByText("Pull requests").length).toBeGreaterThan(0);
	},
});

/** The complete table behind "Show all" of the people: its search, its order by name, and the automation apart from the people. */
export const AllPeople = meta.story({
	args: { view: "people" },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("searchbox", { name: "Search people" })).toBeVisible();
		const people = canvas.getByRole("table", { name: "People" });
		await expect(within(people).queryByText("dependabot[bot]")).toBeNull();
		await expect(canvas.getByText("Automation · 2")).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Trends" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "How contributions are counted" }));
		await expect(await screen.findByText(/Contributions total/u)).toBeVisible();
	},
});

/** All of the work behind "Show all": it keeps the filters and the period, and has the copy as text. */
export const AllWork = meta.story({
	args: { view: "all-work" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("heading", { name: "Trends" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Copy as text" })).toBeVisible();
		await expect(canvas.getByText(/^History since .* for 2 of 2 repositories\.$/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("combobox", { name: "Team" }));
		await userEvent.click(
			within(await settledPopup()).getByRole("option", { name: "Platform / Payments" }),
		);
		await expect(args.onTeamChange).toHaveBeenCalledWith("payments");
	},
});

/** Part of the history is not in yet. The period line says since when and for how many, once. */
export const PartialHistory = meta.story({
	args: (() => {
		const people = {
			...NORMAL_PEOPLE,
			coverage: { since: daysBefore(40), completeRepositories: 1, totalRepositories: 2 },
		};
		return { people: readyPeople(people), overview: overviewOf({ people }) };
	})(),
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Data since /u)).toBeVisible();
		await expect(canvas.getByText("1 of 2 repositories not fully synced")).toBeVisible();
		await expect(canvas.queryByText(/^History since/u)).toBeNull();
	},
});

/** The read cannot answer the filters of the bar: all of the work has no list and no copy. */
export const AllWorkWithoutList = meta.story({
	args: { view: "all-work", timeline: undefined, team: "platform" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Team" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Copy as text" })).toBeNull();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

/** Nobody contributed in the period: the people say so once. */
export const Empty = meta.story({
	args: {
		people: readyPeople(peopleOf([])),
		overview: overviewOf({ people: peopleOf([]) }),
		timeline: {
			status: "ready",
			stale: false,
			items: [],
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No activity in this period")).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Overview" })).toBeNull();
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent("Everyone");
	},
});

/** The people are still on their way. The period and the scope can already change. */
export const Loading = meta.story({
	args: {
		people: { status: "loading" },
		overview: overviewOf({}),
		facets: undefined,
		timeline: { status: "loading" },
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvasElement.querySelector('[data-slot="skeleton"]')).not.toBeNull();
		await expect(canvas.getByRole("combobox", { name: "Team" })).toBeVisible();
	},
});

const retry = fn();

/** The people read failed. The table says so once and offers the retry, and the trends of the same read are absent. */
export const Failed = meta.story({
	args: {
		people: { status: "error", pending: false, onRetry: retry, error: new Error("Unavailable") },
		overview: overviewOf({}),
	},
	play: async ({ canvas, userEvent }) => {
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("We could not load work");
		await userEvent.click(within(alert).getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
		await expect(canvas.queryByRole("heading", { name: "Trends" })).toBeNull();
	},
});

/** A read of the charts failed, so some are missing. The page says that, and the people stay. */
export const OverviewReadFailed = meta.story({
	args: {
		overview: overviewOf({ people: NORMAL_PEOPLE }),
		overviewError: { pending: false, onRetry: fn(), error: new Error("Unavailable") },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load all charts")).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
	},
});

/** 250 people: the complete table shows them in pages. */
export const ManyPeople = meta.story({
	args: {
		view: "people",
		...(() => {
			const people = peopleOf(LARGE_PEOPLE);
			return { people: readyPeople(people), overview: overviewOf({ people }) };
		})(),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status", { name: "Results" })).toHaveTextContent("250 people");
		await expect(canvas.getByRole("button", { name: "Go to next page" })).toBeVisible();
	},
});

const longName = {
	...elodie,
	reference: {
		...elodie.reference,
		title: "Élodie-Marguerite Brière de la Fontaine-Lindqvist van der Westhuizen",
	},
};

/** A long name and a long title wrap or cut inside their cell. Nothing pushes the page sideways. */
export const LongNames = meta.story({
	args: (() => {
		const people = peopleOf(
			PEOPLE.map((row) =>
				row.person.id === elodie.id
					? {
							...row,
							person: longName,
							lastWork: lastWorkOn(longTitlePullRequest, daysBefore(2)),
						}
					: row,
			),
		);
		return { people: readyPeople(people), overview: overviewOf({ people, summary: CHAT_SUMMARY }) };
	})(),
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(/Fontaine-Lindqvist/u)[0]).toBeVisible();
		await expectNoPageOverflow();
	},
});

/**
 * A workspace with Slack and Outline and no tool with code. The page shows what each tool
 * counted and its year. It has no people and no trends, because both come from the read of the
 * code tools.
 */
export const WithoutCode = meta.story({
	args: {
		itemsOnly: true,
		people: { status: "loading" },
		overview: overviewOf({ summary: NO_CODE_SUMMARY, year: NO_CODE_YEAR }),
		facets: { teams: TEAMS, repositories: [] },
		toolFilter: <ActivityToolFilter choices={noCodeSources} onChange={fn()} />,
	},
	play: async ({ canvas, userEvent }) => {
		// The charts stand behind the cards of the tools.
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		const activity = within(await canvas.findByRole("table", { name: "Activity" }));
		await expect(activity.getByText("Replies")).toBeVisible();
		await expect(activity.getByText("Documents updated")).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Trends" })).toBeNull();
		await expect(canvas.queryByRole("table", { name: "People" })).toBeNull();
		await expect(canvas.queryByRole("combobox", { name: "Repository" })).toBeNull();
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390", isRotated: false } },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
		await expectOneBarAboveTheSections(canvasElement);
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
	},
});
