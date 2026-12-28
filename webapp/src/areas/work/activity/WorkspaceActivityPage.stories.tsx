import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { AwaitingReview } from "@/areas/workspaces/people/MemberWork";
import { rosterWork } from "@/areas/workspaces/people/team-roster-fixtures";
import {
	OVERVIEW,
	readyOverview,
	AUTOMATION,
	PEOPLE,
	peopleOf,
	readyPeople,
	REPOSITORIES,
	TEAMS,
	WORKSPACE_WORK_LOG,
} from "@/stories/activity-story-data";
import { withProvider, withStandardPage } from "@/stories/decorators";
import { settledPopup } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";
import { ActivityWeeklySummary } from "./ActivityWeeklySummary";

import { workReference } from "@/lib/provider/provider-terms";
import type { CopyWorkActionProps } from "./CopyWorkAction";
import { WorkEvents } from "./WorkEventSequence";
import { WorkspaceActivityPage } from "./WorkspaceActivityPage";

const copy: CopyWorkActionProps = {
	open: false,
	onOpenChange: fn(),
	state: { status: "loading" },
	onCopy: fn(),
};

const meta = preview.meta({
	component: WorkspaceActivityPage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		headingId: "workspace-activity-heading",
		personLink: (person) => <a href={`/w/orbit/people/scm-${person.id}`} />,
		view: "people",
		onViewChange: fn(),
		providerType: "GITHUB",
		period: { kind: "preset", preset: "90d" },
		onPeriodChange: fn(),
		team: undefined,
		onTeamChange: fn(),
		repo: [],
		onRepoChange: fn(),
		order: { sort: "last-work", desc: true },
		onOrderChange: fn(),
		people: readyPeople(peopleOf(PEOPLE, { automation: AUTOMATION })),
		facets: { teams: TEAMS, repositories: REPOSITORIES },
		timeline: {
			status: "ready",
			stale: false,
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
				order: args.order,
			}}
		>
			{(filters, update) => (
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
					onOrderChange={(order) => {
						update({ order });
						args.onOrderChange(order);
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const headings = canvas
			.getAllByRole("heading", { level: 2 })
			.map((heading) => heading.textContent);
		await expect(headings).toStrictEqual([
			"Latest activity",
			"Project activity by person",
			"Automation",
		]);
		await expect(canvas.getByText(/^History since .* for 2 of 2 repositories\.$/u)).toBeVisible();
		const people = canvas.getByRole("table", { name: "People" });
		// A wide screen keeps the page to its readable width, so names and figures stay close.
		await expect(people.getBoundingClientRect().width).toBeLessThanOrEqual(1152);
		// Automation stays out of the people.
		await expect(within(people).queryByText("dependabot[bot]")).not.toBeInTheDocument();
		const automation = within(canvas.getByRole("region", { name: "Automation" }));
		await expect(automation.getByText("Bot")).toBeVisible();
		await expect(automation.getByText("Treated as automation")).toBeVisible();
		await expect(automation.getByText("14 contributions")).toBeVisible();
		await userEvent.click(canvas.getByRole("combobox", { name: "Team" }));
		const options = within(await settledPopup()).getAllByRole("option");
		await expect(options.map((option) => option.textContent)).toStrictEqual([
			"Everyone",
			"Platform",
			"Platform / Payments",
			"Web",
		]);
		await userEvent.click(screen.getByRole("option", { name: "Platform / Payments" }));
		await expect(args.onTeamChange).toHaveBeenCalledWith("32");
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
		team: "32",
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
			canvas.getByText("History is incomplete for the 2 repositories. Counts may be low."),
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
		await expect(canvas.getByText("No project activity in this range")).toBeVisible();
		await expect(
			canvas.queryByRole("heading", { name: "Latest activity" }),
		).not.toBeInTheDocument();
		await expect(canvas.getByRole("combobox", { name: "Team" })).toHaveTextContent("Everyone");
	},
});

export const GitLab = meta.story({
	decorators: [withProvider("GITLAB")],
	args: { providerType: "GITLAB" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: /Merge requests/u })).toBeVisible();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

const NARROW = {
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
} as const;

export const Reflow = meta.story(NARROW);

export const Loading = meta.story({
	args: { people: { status: "loading" }, facets: undefined, timeline: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "People" })).toHaveAttribute(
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
		await expect(alert).toHaveTextContent("Couldn’t load people");
		await userEvent.click(within(alert).getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
		// The team still says what the page asked for, so the reader can pick another.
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
		await expect(canvas.getByRole("alert")).toHaveTextContent("Couldn’t load recent activity");
		await expect(canvas.getByRole("table", { name: "People" })).toBeVisible();
	},
});

/** Changing views keeps a person's search and the shared scope controls. */
export const SwitchViews = meta.story({
	play: async ({ canvas, userEvent }) => {
		const search = canvas.getByRole("searchbox", { name: "Search people" });
		await userEvent.type(search, "Ada");
		// The Overview panel stays mounted to keep the search, so it is hidden, not removed. UI SDK
		// hides it only once its exit animation completes, so the play waits for that.
		const overviewPanel = canvas.getByRole("tabpanel", { name: "Overview" });
		const table = canvas.getByRole("table", { name: "People" });
		await expect(table.querySelectorAll("tbody tr")).toHaveLength(1);
		await userEvent.click(canvas.getByRole("tab", { name: "Timeline" }));
		await expect(canvas.getByRole("tab", { name: "Timeline" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await waitFor(async () => {
			await expect(canvas.getByRole("tabpanel", { name: "Timeline" })).toBeVisible();
			await expect(overviewPanel).not.toBeVisible();
			await expect(table).not.toBeVisible();
		});
		await expect(canvas.getByRole("combobox", { name: "Repository" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: /Copy as text/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Overview" }));
		await expect(canvas.getByRole("tab", { name: "Overview" })).toHaveAttribute(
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
		await expect(canvas.getByRole("alert")).toHaveTextContent("Couldn’t load activity filters");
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

export const WorkThisWeek = meta.story({
	args: {
		weeklySummary: (
			<ActivityWeeklySummary
				providerType="GITHUB"
				state={readyOverview(OVERVIEW)}
				week={{ onChange: fn() }}
			/>
		),
		workEvents: ({ work, people, lastOccurredAt, actions }) =>
			work &&
			people && (
				<WorkEvents
					reference={workReference("GITHUB", work)}
					providerType="GITHUB"
					personLink={(person) => <a href={`/w/orbit/people/scm-${person.id}`} />}
					state={{
						status: "ready",
						rows: actions
							.flatMap(({ kind, count }) => Array.from({ length: count }, () => kind))
							.reverse()
							.flatMap((kind, index, kinds) => {
								const person = people[index % people.length];
								return person
									? [
											{
												id: String(index),
												kind,
												person,
												occurredAt: new Date(
													lastOccurredAt.getTime() - (kinds.length - 1 - index) * 60_000,
												),
											},
										]
									: [];
							}),
						hasMore: false,
						isLoadingMore: false,
						onLoadMore: fn(),
					}}
				/>
			),
		waiting: <AwaitingReview workspaceSlug="orbit" work={rosterWork} />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Awaiting review" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Recover the cursor/u })).toBeVisible();
		await expect(
			canvas.queryByRole("link", { name: /Expire cached tenant/u }),
		).not.toBeInTheDocument();
	},
});
