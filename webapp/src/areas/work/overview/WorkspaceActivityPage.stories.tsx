import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ActivityPeople, SourceActivitySummary } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import {
	AUTOMATION,
	elodie,
	LARGE_PEOPLE,
	lastWorkOn,
	longTitlePullRequest,
	PEOPLE,
	peopleOf,
	readyPeople,
	REPOSITORIES,
	spanOf,
	TEAMS,
	WORKSPACE_WORK_LOG,
} from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { settledPopup } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";
import { overviewFromReads } from "./overview-reads";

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

const PERIOD = { label: "Last 90 days", previous: "The previous 90 days" };
const SPAN = spanOf("90d");
/** The server counts by UTC day. */
const utcDay = (days: number) => {
	const day = daysBefore(days);
	return new Date(Date.UTC(day.getUTCFullYear(), day.getUTCMonth(), day.getUTCDate()));
};
const CHAT = { provider: "SLACK", sourceKey: "slack:T1", name: "Slack" };

/** What the chat tool counted, day by day: more in this period than in the one before. */
const CHAT_SUMMARY: SourceActivitySummary = {
	current: {
		...SPAN,
		counts: [3, 9, 20, 34, 48, 61, 75].flatMap((day, index) => [
			{ origin: CHAT, kind: "CREATED", day: utcDay(day), count: 2 + (index % 3) },
			{ origin: CHAT, kind: "REPLIED", day: utcDay(day), count: 5 + index },
		]),
	},
	previous: {
		from: daysBefore(180),
		to: SPAN.from,
		counts: [
			{ origin: CHAT, kind: "CREATED", day: utcDay(120), count: 9 },
			{ origin: CHAT, kind: "REPLIED", day: utcDay(120), count: 31 },
		],
	},
};

/** The same tool over the last year, for its calendar. */
const CHAT_YEAR: SourceActivitySummary = {
	current: {
		from: daysBefore(365),
		to: SPAN.to,
		counts: Array.from({ length: 40 }, (_, index) => ({
			origin: CHAT,
			kind: "REPLIED",
			day: utcDay(3 + index * 9),
			count: 1 + (index % 5),
		})),
	},
	previous: { from: daysBefore(730), to: daysBefore(365), counts: [] },
};

const DOCS = { provider: "OUTLINE", sourceKey: "outline:1", name: "Outline" };

/** Each tool's own words for what it counts. */
const COUNT_WORDS: Record<string, Record<string, string>> = {
	[CHAT.provider]: { CREATED: "First messages", REPLIED: "Replies" },
	[DOCS.provider]: { CREATED: "Documents created", UPDATED: "Documents updated" },
};

/** A workspace with a chat tool and a document tool, and no tool with code. */
const NO_CODE_SUMMARY: SourceActivitySummary = {
	current: {
		...SPAN,
		counts: [
			...CHAT_SUMMARY.current.counts,
			...[5, 12, 30, 44, 70].flatMap((day, index) => [
				{ origin: DOCS, kind: "CREATED", day: utcDay(day), count: 1 + (index % 2) },
				{ origin: DOCS, kind: "UPDATED", day: utcDay(day), count: 3 + index },
			]),
		],
	},
	previous: {
		from: daysBefore(180),
		to: SPAN.from,
		counts: [
			{ origin: CHAT, kind: "CREATED", day: utcDay(120), count: 9 },
			{ origin: CHAT, kind: "REPLIED", day: utcDay(120), count: 31 },
			{ origin: DOCS, kind: "UPDATED", day: utcDay(120), count: 12 },
		],
	},
};
const NO_CODE_YEAR: SourceActivitySummary = {
	...CHAT_YEAR,
	current: {
		...CHAT_YEAR.current,
		counts: [
			...CHAT_YEAR.current.counts,
			...Array.from({ length: 25 }, (_, index) => ({
				origin: DOCS,
				kind: "UPDATED",
				day: utcDay(6 + index * 14),
				count: 1 + (index % 4),
			})),
		],
	},
};
const noCodeSources = activitySources(
	[
		{ origin: CHAT, url: "https://acme.slack.com" },
		{ origin: DOCS, url: "https://docs.acme.example" },
	].map((tool) => ({
		availability: "AVAILABLE" as const,
		kind: "tool",
		noun: { one: "tool", many: "tools" },
		...tool,
	})),
);

/** The overview as the route makes it from its reads, with each tool's words as the tool gives them. */
function overviewOf(reads: {
	people?: ActivityPeople;
	summary?: SourceActivitySummary;
	year?: SourceActivitySummary;
}) {
	return overviewFromReads({
		period: PERIOD,
		...reads,
		activityLabel: (provider, kind) => COUNT_WORDS[provider]?.[kind],
	});
}

const NORMAL_PEOPLE = peopleOf(PEOPLE, { automation: AUTOMATION });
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
		facets: { teams: TEAMS, repositories: REPOSITORIES },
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
 * The page from top to bottom: the filters and the period, the charts of the overview, then one
 * table of the people with their latest work. Automation is a count under the table.
 */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Work" })).toBeVisible();
		const people = canvas.getByRole("table", { name: "Work" });
		await expect(within(people).getByText("Bob Brenner")).toBeVisible();
		await expect(within(people).queryByText("dependabot[bot]")).toBeNull();
		await expect(canvas.getByText("Automation · 2")).toBeVisible();
		// The people stand under the overview, and the trends open with the other charts.
		await expect(
			canvas.getByRole("heading", { name: "Overview" }).compareDocumentPosition(people),
		).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await expect(canvas.queryByRole("heading", { name: "Trends" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show all charts" }));
		await expect(await canvas.findByRole("heading", { name: "Trends" })).toBeVisible();
		const activity = within(canvas.getByRole("table", { name: "Activity" }));
		await expect(activity.getByRole("columnheader", { name: "Last 90 days" })).toBeVisible();
		await expect(activity.getByText("Replies")).toBeVisible();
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
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
	},
});
