import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import {
	AUTOMATION,
	gitLabMergeRequest,
	gitLabUser,
	LARGE_PEOPLE,
	lastWorkOn,
	PEOPLE,
	peopleOf,
	pipelinesProject,
	readyPeople,
	REPOSITORIES,
	TEAMS,
} from "@/stories/activity-story-data";
import { trendBlocks } from "@/stories/charts";
import { withStandardPage } from "@/stories/decorators";
import { merge, pull } from "@/stories/integrations/examples";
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
import { tableExample } from "@/stories/work-groups";
import { overviewWorld, worldOverview } from "@/stories/world-overview";

import { ActivityProvider } from "@/areas/work/activity/activity-grammar";
import { activitySources } from "@/areas/work/activity/activity-source";
import { ActivityToolFilter } from "@/areas/work/activity/ActivityToolFilter";
import { WorkScopeControl } from "@/areas/work/WorkScopeControl";
import { WorkspaceActivityPage } from "./WorkspaceActivityPage";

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
		table: tableExample,
		period: { kind: "preset", preset: "90d" },
		onPeriodChange: fn(),
		team: undefined,
		onTeamChange: fn(),
		repo: [],
		onRepoChange: fn(),
		people: readyPeople(NORMAL_PEOPLE),
		overview: overviewOf({
			people: NORMAL_PEOPLE,
			summary: CHAT_SUMMARY,
			years: CHAT_YEAR,
		}),
		listLink: (query) => <DetailStackLink entry={{ kind: "list", id: query }} />,
		toolFilter: <ActivityToolFilter choices={chatSource} onChange={fn()} />,
		// All tools are chosen, so the bar has no filter of one tool.
		facets: { teams: TEAMS, repositories: [] },
	},
	argTypes: {
		toolFilter: { control: false },
		overview: { control: false },
		listLink: { control: false },
		table: { control: false },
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
 * card per tool in the order of the registry, then its work in groups. The other charts stay
 * closed.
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
		const table = canvas.getByRole("table", { name: "Work" });
		// The table stands under the overview, and the trends open with the other charts.
		await expect(
			canvas.getByRole("heading", { name: "Overview" }).compareDocumentPosition(table),
		).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await expect(canvas.queryByRole("heading", { name: "Trends" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Show all charts" })).toBeVisible();
	},
});

/**
 * The same page with every chart open. The trends of each code tool stand under the name of that
 * tool. The cards and "Activity" count the requests, so the trends have no block of them.
 */
export const AllCharts = meta.story({
	args: FIVE_TOOLS,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		const trends = within(await canvas.findByRole("region", { name: "Trends" }));
		for (const tool of ["GitHub", "GitLab"]) {
			await expect(trendBlocks(trends.getByRole("region", { name: tool }))).toEqual([
				"Reviews",
				"Comments",
				"Issues",
			]);
		}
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
		const trends = await canvas.findByRole("region", { name: "Trends" });
		await expect(within(trends).getByText(TOOL_NAMES[0] ?? "")).toBeVisible();
		await expect(trendBlocks(trends)).toEqual(["Reviews", "Comments", "Issues"]);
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

/** Nobody contributed in the period: no charts of nothing, and the table stays. */
export const Empty = meta.story({
	args: {
		people: readyPeople(peopleOf([])),
		overview: overviewOf({ people: peopleOf([]) }),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Overview" })).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Trends" })).toBeNull();
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent("Everyone");
	},
});

/** The people are still on their way. The period and the scope can already change. */
export const Loading = meta.story({
	args: {
		people: { status: "loading" },
		overview: overviewOf({}),
		facets: undefined,
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvasElement.querySelector('[data-slot="skeleton"]')).not.toBeNull();
		await expect(canvas.getByRole("combobox", { name: "Team" })).toBeVisible();
	},
});

const retry = fn();

/** The people read failed. The page says so once and offers the retry, and the trends of the same read are absent. */
export const Failed = meta.story({
	args: {
		people: { status: "error", pending: false, onRetry: retry, error: new Error("Unavailable") },
		overview: overviewOf({}),
	},
	play: async ({ canvas, userEvent }) => {
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("We could not load trends");
		await userEvent.click(within(alert).getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
		await expect(canvas.queryByRole("heading", { name: "Trends" })).toBeNull();
	},
});

/** A read of the charts failed, so some are missing. The page says that, and the table stays. */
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

/**
 * A workspace with Slack and Outline and no tool with code. The page shows what each tool
 * counted and its year. It has no people and no trends, because both come from the read of the
 * code tools.
 */
export const WithoutCode = meta.story({
	args: {
		itemsOnly: true,
		people: { status: "loading" },
		overview: overviewOf({ summary: NO_CODE_SUMMARY, years: NO_CODE_YEAR }),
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
