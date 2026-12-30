import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { pull } from "@/stories/integrations/examples";

import { LineTabsLink, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import {
	AUTOMATION,
	PEOPLE,
	GITLAB_WORK_LOG,
	gitLabUser,
	pipelinesProject,
	peopleOf,
	readyPeople,
	REPOSITORIES,
	TEAMS,
	WORKSPACE_WORK_LOG,
} from "@/stories/activity-story-data";
import { atlasWeek } from "@/stories/atlas-activity";
import { withStandardPage } from "@/stories/decorators";
import { settledPopup } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";

import { ActivityProvider } from "./activity-grammar";
import { activitySources } from "./activity-source";
import { ActivityToolFilter } from "./ActivityToolFilter";
import { ActivityPeriodSection, ActivityViews } from "./ActivityViews";
import type { CopyWorkActionProps } from "./CopyWorkAction";
import { WorkspaceActivityPage } from "./WorkspaceActivityPage";

const copy: CopyWorkActionProps = {
	open: false,
	onOpenChange: fn(),
	state: { status: "loading" },
	onCopy: fn(),
};

const meta = preview.meta({
	component: WorkspaceActivityPage,
	subcomponents: { ActivityViews, ActivityPeriodSection },
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		headingId: "workspace-activity-heading",
		view: "people",
		onViewChange: fn(),
		period: { kind: "preset", preset: "90d" },
		onPeriodChange: fn(),
		team: undefined,
		onTeamChange: fn(),
		repo: [],
		onRepoChange: fn(),
		byName: false,
		onByNameChange: fn(),
		people: readyPeople(peopleOf(PEOPLE, { automation: AUTOMATION })),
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
	render: (args, { id }) => (
		<StatefulPatch
			initial={{
				view: args.view,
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
						onViewChange={(view) => {
							update({ view });
							args.onViewChange(view);
						}}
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

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("tab", { name: "People", selected: true })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Items" }));
		await expect(canvas.getByRole("tab", { name: "Items", selected: true })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Copy as text" })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Trends" }));
		await expect(args.onViewChange).toHaveBeenCalledWith("trends");
		await expect(canvas.queryByRole("button", { name: "Copy as text" })).toBeNull();
		await expect(canvas.getByRole("region", { name: "Last 90 days" })).toBeVisible();
		await expect(canvas.getByRole("tablist", { name: "Activity category" })).toBeVisible();
		await expect(canvas.queryByText(/Contributions total/u)).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: /How contributions are counted/u }));
		await expect(await screen.findByText(/Contributions total/u)).toBeVisible();
	},
});

export const People = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const headings = canvas
			.getAllByRole("heading", { level: 2 })
			.map((heading) => heading.textContent);
		await expect(headings).toStrictEqual(["Activity by person", "Automation", "Latest activity"]);
		await expect(canvas.getByText(/^History since .* for 2 of 2 repositories\.$/u)).toBeVisible();
		const people = canvas.getByRole("table", { name: "People" });
		// A wide screen keeps the page to its readable width, so names and figures stay close.
		await expect(people.getBoundingClientRect().width).toBeLessThanOrEqual(1152);
		// Automation stays out of the people.
		await expect(within(people).queryByText("dependabot[bot]")).not.toBeInTheDocument();
		const automation = within(canvas.getByRole("region", { name: "Automation" }));
		await expect(automation.getByText("Bot")).toBeVisible();
		await expect(automation.getByText("Treated as automation")).toBeVisible();
		await expect(automation.getByText("dependabot[bot]")).toBeVisible();
		await userEvent.click(canvas.getByRole("combobox", { name: "Team" }));
		const options = within(await settledPopup()).getAllByRole("option");
		await expect(options.map((option) => option.textContent)).toStrictEqual([
			"Everyone",
			"Platform",
			"Platform / Payments",
			"Web",
		]);
		await userEvent.click(screen.getByRole("option", { name: "Platform / Payments" }));
		await expect(args.onTeamChange).toHaveBeenCalledWith("payments");
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent(
			"Platform / Payments",
		);
	},
});

/** While the next period loads, everything that counts it is marked as the previous one's. */
export const Stale = meta.story({
	args: {
		people: {
			status: "ready",
			people: peopleOf(PEOPLE, { automation: AUTOMATION }),
			stale: true,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "People" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		const automation = canvas.getByRole("region", { name: "Automation" });
		await expect(automation.querySelector("[aria-busy='true']")).not.toBeNull();
	},
});

/** One team is picked, and some repositories' history is complete: the note says since when, and for how many. */
export const PartialHistory = meta.story({
	args: {
		team: "payments",
		people: readyPeople({
			...peopleOf(PEOPLE),
			coverage: { since: daysBefore(400), completeRepositories: 1, totalRepositories: 2 },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^History since .* for 1 of 2 repositories\.$/u)).toBeVisible();
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent(
			"Platform / Payments",
		);
	},
});

/**
 * No repository's history is complete yet, so the counts can be low, and the page says so. A
 * workspace with no teams has no team to pick.
 */
export const NoCompleteHistory = meta.story({
	args: {
		facets: { teams: [], repositories: REPOSITORIES },
		people: readyPeople({
			...peopleOf(PEOPLE),
			coverage: { completeRepositories: 0, totalRepositories: 2 },
		}),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"The history of the 2 repositories is not complete yet, so the counts can be low.",
			),
		).toBeVisible();
		await expect(canvas.queryByRole("combobox", { name: "Team" })).not.toBeInTheDocument();
	},
});

/** Nobody contributed in the period; the period and the team can still change. */
export const Empty = meta.story({
	args: {
		people: readyPeople(peopleOf([])),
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
		// The people say it once; recent activity does not say it again.
		await expect(canvas.getByText("No activity from people in this period")).toBeVisible();
		await expect(
			canvas.queryByRole("heading", { name: "Latest activity" }),
		).not.toBeInTheDocument();
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent("Everyone");
	},
});

const project = {
	id: pipelinesProject.id,
	key: "aet/pipelines",
	reference: pipelinesProject.reference,
};
const choices = activitySources([...REPOSITORIES, project].map((item) => item.reference));
const github = choices.find((choice) => choice.provider === "GITHUB");
const gitlab = choices.find((choice) => choice.provider === "GITLAB");
const gitlabPeople = peopleOf(
	PEOPLE.slice(0, 2).map((row) => ({
		...row,
		person: gitLabUser(row.person),
		lastWork: undefined,
	})),
);

export const InWork = meta.story({
	decorators: [
		(Story) => (
			<PageSectionContext
				value={{
					title: "Work",
					tabs: (
						<LineTabsRail
							render={<nav aria-label="Work" />}
							className="justify-start gap-x-4 gap-y-1"
						>
							<LineTabsLink render={<a href="#yours">Yours</a>} />
							<LineTabsLink
								render={
									<a href="#workspace" aria-current="page">
										Workspace
									</a>
								}
							/>
							<LineTabsLink render={<a href="#my-reviews">My reviews</a>} />
						</LineTabsRail>
					),
				}}
			>
				<Story />
			</PageSectionContext>
		),
	],
	args: {
		view: "timeline",
		period: { kind: "preset", preset: "30d" },
		facets: { teams: [], repositories: [] },
		people: { status: "loading" },
		toolFilter: <ActivityToolFilter choices={choices} onChange={fn()} />,
		timeline: {
			status: "ready",
			stale: false,
			period: { kind: "preset", preset: "30d" },
			workspaceSlug: "acme",
			items: [...WORKSPACE_WORK_LOG.slice(0, 4), ...GITLAB_WORK_LOG.slice(3, 5)],
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { current: "page" })).toHaveTextContent("Workspace");
		const views = canvas.getByRole("tablist", { name: "Work of the workspace" });
		await expect(views).toHaveAttribute("data-variant", "default");
		const copyAction = canvas.getByRole("button", { name: "Copy as text" });
		await expect(canvas.getByRole("heading", { name: "Last 30 days" })).toHaveClass("sr-only");
		if (window.innerWidth >= 1200) {
			await expect(copyAction.getBoundingClientRect().top).toBe(views.getBoundingClientRect().top);
		}
		await expectNoPageOverflow();
	},
});

export const MixedSources = meta.story({
	render: (args) => (
		<StatefulPatch initial={{ source: github?.sourceKey }}>
			{({ source }, update) => {
				const lab = source === gitlab?.sourceKey;
				const selected = lab ? gitlab : github;
				return (
					<ActivityProvider value={selected?.provider}>
						<WorkspaceActivityPage
							{...args}
							toolFilter={
								<ActivityToolFilter
									choices={choices}
									selected={selected}
									onChange={(next) => update({ source: next })}
								/>
							}
							facets={lab ? { teams: [], repositories: [project] } : args.facets}
							people={
								lab
									? readyPeople({
											...gitlabPeople,
											teams: [],
											repositories: [project],
											coverage: {
												...gitlabPeople.coverage,
												totalRepositories: 1,
												completeRepositories: 1,
											},
										})
									: args.people
							}
							timeline={
								lab
									? {
											status: "ready",
											stale: false,
											items: GITLAB_WORK_LOG.slice(3, 5),
											hasMore: false,
											isLoadingMore: false,
											onLoadMore: fn(),
											copy,
										}
									: args.timeline
							}
						/>
					</ActivityProvider>
				);
			}}
		</StatefulPatch>
	),
	play: async ({ canvas, userEvent }) => {
		await expect(
			within(canvas.getByRole("table", { name: "People" })).getByRole("columnheader", {
				name: /Pull requests/u,
			}),
		).toBeVisible();
		const latest = within(canvas.getByRole("list", { name: "Latest activity" }));
		await expect(latest.getByRole("link", { name: /#2301.*GitHub/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("combobox", { name: "Tool" }));
		await userEvent.click(await screen.findByRole("option", { name: /GitLab/u }));
		await expect(canvas.getByRole("columnheader", { name: /Merge requests/u })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /!2287.*GitLab/u })).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /#2301.*GitHub/u })).not.toBeInTheDocument();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const ByItemDark = meta.story({
	args: { view: "timeline" },
	globals: { theme: "dark", viewport: { value: "reflow" } },
});

const NARROW = {
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
} as const;

export const Reflow = meta.story(NARROW);

export const FilteredReflow = meta.story({
	...NARROW,
	args: {
		view: "timeline",
		toolFilter: <ActivityToolFilter choices={choices} selected={github} onChange={fn()} />,
		team: "payments",
		facets: { teams: TEAMS, repositories: REPOSITORIES.slice(0, 1) },
		repo: ["hephaestus-build/Hephaestus"],
	},
	play: async ({ canvas, userEvent, args }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByRole("button", { name: "Copy as text" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(args.onRepoChange).toHaveBeenCalledWith([]);
		await expect(canvas.getByRole("group", { name: "Filters" })).toHaveFocus();
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { people: { status: "loading" }, facets: undefined, timeline: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Loading people" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

const retry = fn();

export const Failed = meta.story({
	args: {
		team: "gone",
		people: { status: "error", pending: false, error: new Error("Team not found"), onRetry: retry },
		facets: undefined,
	},
	play: async ({ canvas, userEvent }) => {
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("We could not load people");
		await userEvent.click(within(alert).getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
		// The filter stays available so the reader can switch back to Everyone.
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent("gone");
	},
});

export const LoadingReflow = meta.story({ ...NARROW, args: Loading.input.args });

export const EmptyReflow = meta.story({ ...NARROW, args: Empty.input.args });

export const FailedReflow = meta.story({ ...NARROW, args: Failed.input.args });

/** The newest work and the people are two reads: one can fail while the other stands. */
export const LatestActivityFailed = meta.story({
	args: {
		timeline: { status: "error", pending: false, error: new Error("Network down"), onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load recent activity");
		await expect(canvas.getByRole("table", { name: "People" })).toBeVisible();
	},
});

/** Changing views keeps a person's search and the shared scope controls. */
export const SwitchViews = meta.story({
	play: async ({ canvas, userEvent }) => {
		const search = canvas.getByRole("searchbox", { name: "Search people" });
		await userEvent.type(search, "Ada");
		// The People panel stays mounted to keep the search, so it is hidden, not removed. UI SDK
		// hides it only once its exit animation completes, so the play waits for that.
		const overviewPanel = canvas.getByRole("tabpanel", { name: "People" });
		const table = canvas.getByRole("table", { name: "People" });
		await expect(table.querySelectorAll("tbody tr")).toHaveLength(1);
		await userEvent.click(canvas.getByRole("tab", { name: "Items" }));
		await expect(canvas.getByRole("tab", { name: "Items" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await waitFor(async () => {
			await expect(canvas.getByRole("tabpanel", { name: "Items" })).toBeVisible();
			await expect(overviewPanel).not.toBeVisible();
			await expect(table).not.toBeVisible();
		});
		await expect(canvas.getByRole("combobox", { name: "Repository" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: /Copy as text/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "People" }));
		await expect(canvas.getByRole("tab", { name: "People" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await waitFor(async () => {
			await expect(overviewPanel).toBeVisible();
			await expect(table).toBeVisible();
		});
		await expect(canvas.getByRole("searchbox", { name: "Search people" })).toHaveValue("Ada");
		await expect(
			canvas.getByRole("table", { name: "People" }).querySelectorAll("tbody tr"),
		).toHaveLength(1);
	},
});

export const TimelineFiltersFailed = meta.story({
	args: {
		view: "timeline",
		team: "payments",
		facets: undefined,
		facetsError: { error: { status: 500 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load activity filters");
		await expect(canvas.getByRole("button", { name: /^Retry$/u })).toBeEnabled();
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent("payments");
		await expect(canvas.getByRole("button", { name: "Copy as text" })).toBeVisible();
	},
});

export const TimelineLoading = meta.story({
	args: { view: "timeline", timeline: { status: "loading" } },
});

export const TimelineEmpty = meta.story({
	args: {
		view: "timeline",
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
});

export const TimelineFailed = meta.story({
	args: {
		view: "timeline",
		timeline: { status: "error", pending: false, error: new Error("Network down"), onRetry: retry },
	},
});

const atlasSources = activitySources([
	...atlasWeek.items.map(({ work }) => work.reference),
	...atlasWeek.sourceItems.map(({ reference }) => reference),
]);

/** A team filter still applies to the Slack activity of its members. */
export const Slack = meta.story({
	args: {
		team: "team:1",
		view: "timeline",
		itemsOnly: true,
		period: atlasWeek.period,
		toolFilter: (
			<ActivityToolFilter
				choices={atlasSources}
				selected={atlasSources.find(({ provider }) => provider === "SLACK")}
				onChange={fn()}
			/>
		),
		timeline: {
			status: "ready",
			stale: false,
			period: atlasWeek.period,
			workspaceSlug: "atlas",
			items: [],
			sourceItems: atlasWeek.sourceItems.filter(
				({ reference }) => reference.origin.provider === "SLACK",
			),
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
			copy,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("tab", { name: "Trends" })).toBeVisible();
		await expect(canvas.queryByRole("tab", { name: "People" })).toBeNull();
		await expect(canvas.getByRole("combobox", { name: "Team" })).toBeVisible();
		await expect(canvas.queryByRole("combobox", { name: "Repository" })).toBeNull();
		await expect(canvas.queryByText(/History since/u)).toBeNull();
		await expect(canvas.getByRole("button", { name: "Copy as text" })).toBeVisible();
		await expect(canvas.getByRole("combobox", { name: "Tool" })).toHaveTextContent("Slack");
		await expect(canvas.getByRole("button", { name: /custom range/u })).toBeVisible();
		const replies = await canvas.findByRole("button", {
			name: /Which map should we cache offline.*Replied/u,
		});
		await userEvent.click(replies);
		await expect(replies).toHaveAttribute("aria-expanded", "true");
		await expectNoPageOverflow();
	},
});

export const TrendsByTool = meta.story({
	args: {
		view: "trends",
		toolFilter: <ActivityToolFilter choices={choices} onChange={fn()} />,
		groups: {
			status: "ready",
			groups: [
				{ source: pull, people: peopleOf(PEOPLE) },
				{ source: project.reference, people: gitlabPeople },
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "GitHub" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "GitLab" })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "People" }));
		await expect(canvas.getAllByRole("table", { name: "People" })).toHaveLength(1);
		await expect(canvas.getAllByLabelText("Search people")).toHaveLength(1);
		await expectNoPageOverflow();
	},
});
export const LoadingTools = meta.story({ args: { view: "trends", groups: { status: "loading" } } });
export const ToolReadFailed = meta.story({
	args: {
		view: "trends",
		groups: { status: "error", pending: false, onRetry: fn(), error: new Error("Unavailable") },
	},
});
export const NoContributors = meta.story({
	args: { view: "trends", groups: { status: "ready", groups: [] } },
});
