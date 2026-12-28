import { screen, expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { idleReviewQueue, reviewQueueHead } from "@/areas/reviews/admin/practice-reviews/fixtures";
import type { ReviewRange } from "@/areas/reviews/admin/practice-reviews/review-range";
import { WorkspaceSetupSummary } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary";
import {
	CompletedOverview,
	Onboarding,
} from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary.stories";
import { withStandardPage } from "@/stories/decorators";
import { Stateful } from "@/stories/stateful";
import { activityPeriod, monthlyBudget, type Phase } from "./overview-activity-fixtures";
import { healthy } from "./overview-fixtures";
import { WorkspaceNow } from "./WorkspaceNow";
import { InProgress, Idle, Held, Delayed } from "./WorkspaceNow.stories";
import { WorkspaceOverviewPage } from "./WorkspaceOverviewPage";
import { WorkspaceReviewActivity } from "./WorkspaceReviewActivity";
import { ThreeFaults } from "./WorkspaceStatus.stories";

const meta = preview.meta({
	component: WorkspaceOverviewPage,
	decorators: [withStandardPage],
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [390, 1440] },
		docs: {
			description: {
				component:
					"Follow the same workspace from its first connection to its first review, live mentoring, interruptions and recovery. Change the period, inspect a trend or open a review. The page uses the same components as the workspace route.",
			},
		},
	},
	args: { workspaceSlug: "orbit", state: { status: "ready", overview: healthy }, onRetry: fn() },
});

function sections(phase: Phase) {
	const setup = phase === "new" ? Onboarding.composed.args : CompletedOverview.composed.args;
	const now = {
		busy: InProgress,
		held: Held,
		new: Idle,
		first: Idle,
		quiet: Idle,
		recovered: Idle,
		fault: Delayed,
	};
	const current = now[phase].composed.args;
	const first = phase === "first";
	const initialQueue = first
		? {
				status: "ready" as const,
				queue: {
					...idleReviewQueue,
					running: 1,
					head: [reviewQueueHead.runningLong],
					finishedLastDay: 0,
					finishedLastHour: 0,
					finishedPerHourLastDay: 0,
				},
			}
		: current.queue;
	const recent = activityPeriod(phase, "today").overview.reviews.complete ?? 0;
	const queue =
		initialQueue.status === "ready"
			? {
					...initialQueue,
					queue: {
						...initialQueue.queue,
						profile: initialQueue.queue.profile ?? {
							arrived:
								initialQueue.queue.running +
								initialQueue.queue.waiting +
								initialQueue.queue.heldForBudget,
							finished: 0,
							groups: [],
							next: [],
						},
						finishedLastHour: Math.min(1, recent),
						finishedLastDay: recent,
						finishedPerHourLastDay: recent / 24,
					},
				}
			: initialQueue;
	const budget = monthlyBudget(phase);
	const active = current.mentoring.status === "ready" ? current.mentoring.activity.active : [];
	const { state } = setup;
	return {
		setupComplete: phase !== "new" && !first,
		setupDetails: (
			<WorkspaceSetupSummary
				{...setup}
				workspaceSlug="orbit"
				state={
					first && state.status === "ready"
						? { ...state, facts: { ...state.facts, firstReview: { status: "none" } } }
						: state
				}
			/>
		),
		now: (
			<WorkspaceNow
				{...current}
				baseline={activityPeriod(phase, "30d").activity.days}
				queue={queue}
				workspaceSlug="orbit"
			/>
		),
		reviewActivity: (
			<Stateful<ReviewRange> initial={phase === "recovered" ? "7d" : "30d"}>
				{(range, setRange) => {
					const { overview, activity, timing, usage, scope, locations, withheldLocations } =
						activityPeriod(phase, range);
					const before = range === "all" ? undefined : activityPeriod(phase, range, true);
					return (
						<WorkspaceReviewActivity
							workspaceSlug="orbit"
							range={range}
							onRangeChange={setRange}
							locations={locations}
							withheldLocations={withheldLocations}
							scope={range === "all" ? { liveOnly: true } : scope}
							previous={
								before
									? { status: "ready", period: { overview: before.overview } }
									: { status: "none" }
							}
							previousActivity={before?.activity}
							previousUsage={before?.usage}
							overview={{ status: "ready", overview, stale: false }}
							mentoring={{ status: "ready", activity: { ...activity, active } }}
							usage={{ status: "ready", usage }}
							budget={budget}
							timing={{ status: "ready", timing, stale: false }}
						/>
					);
				}}
			</Stateful>
		),
	};
}

/** Read each operation in place. Open a review from its work or follow a chart to the records for that day. */
export const FullOverview = meta.story({
	args: { ...sections("busy") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("4 running")).toBeVisible();
		await expect(canvas.queryByText("Setup complete")).toBeNull();
		await expect(canvas.getByText("Lee Park")).toBeVisible();
		await expect(canvas.getByText("63 runs")).toBeVisible();
		await expect(canvas.getByText("20 after reviews")).toBeVisible();
		await expect(canvas.getByText("43 from messages")).toBeVisible();
		await expect(canvas.getByText("11 people")).toBeVisible();
		await expect(canvas.queryByRole("combobox", { name: "Date in review activity" })).toBeNull();
		await expect(canvas.getByRole("link", { name: "7 in Hephaestus delivered" })).toHaveAttribute(
			"href",
			expect.stringContaining("location=PRACTICE_PAGES"),
		);
		const github = canvas.getByRole<HTMLAnchorElement>("link", { name: /GitHub delivered/u });
		await expect(new URL(github.href).searchParams.get("location")).toBe("GITHUB");
		const withheld = canvas.getByRole<HTMLAnchorElement>("link", { name: /GitHub withheld/u });
		const heldSearch = new URL(withheld.href).searchParams;
		await expect(heldSearch.get("location")).toBe("GITHUB");
		await expect(heldSearch.get("state")).toContain("WITHHELD");
		await expect(heldSearch.get("from")).toBe(new URL(github.href).searchParams.get("from"));
		await expect(canvas.queryByText("Recent comments")).toBeNull();
		await expect(canvas.getByRole("list", { name: "Test outcomes" })).toBeVisible();
		await expect(canvas.getByText("10 tests")).toBeVisible();
		await expect(canvas.getByText("5 version comparisons")).toBeVisible();
		await expect(canvas.getByText("3 saved cases")).toBeVisible();
		await expect(canvas.getByText("4 versions tested")).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Mentoring outcomes" })).toBeVisible();
		await expect(canvas.getByText(/1,467 tokens|1.467 tokens/u)).toBeVisible();
	},
});
/** Start without Git or a model. Each incomplete step links to the place to finish it. */
export const NewWorkspace = meta.story({
	args: {
		...sections("new"),
		state: {
			status: "ready",
			overview: {
				...healthy,
				integrations: { connected: [], faults: [] },
				reviews: { ...healthy.reviews, sourceReady: false, automatic: false, onRequest: false },
				practicesChosen: false,
				hasRuns: false,
				firstReviewAvailable: false,
				models: {
					...healthy.models,
					reviewReady: false,
					reviewModel: undefined,
					budget: undefined,
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Connect a source/u })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Now" })).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Activity" })).toBeNull();
	},
});
/** Setup remains open while the first review runs. No results have been recorded yet. */
export const FirstReview = meta.story({
	args: {
		...sections("first"),
		state: { status: "ready", overview: { ...healthy, firstReviewAvailable: false } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Now" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Activity" })).toBeVisible();
		await expect(canvas.queryByRole("slider", { name: "Date for run time" })).toBeNull();
		await expect(canvas.getByText("Median review wait 3 s")).toBeVisible();
	},
});
/** Setup is complete. There is history, but no work in progress. */
export const ReadyAndIdle = meta.story({
	args: sections("quiet"),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing waits or runs.")).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Mentoring outcomes" })).toBeVisible();
	},
});
const heldBudget = monthlyBudget("held").report;
/** A budget hold keeps past activity visible and identifies the paused budget. */
export const BudgetHold = meta.story({
	args: {
		...sections("held"),
		state: {
			status: "ready",
			overview: {
				...healthy,
				models: {
					...healthy.models,
					budgetReached: true,
					budget: {
						spentUsd: heldBudget.instanceTotalCostUsd,
						budgetUsd: heldBudget.instanceMonthlyBudgetUsd,
					},
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Paused")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Monthly budget" })).toHaveAttribute(
			"href",
			expect.stringContaining("/admin/usage"),
		);
	},
});
/** The queue, models and Slack need attention at the same time. */
export const NeedsAttention = meta.story({
	args: { ...sections("fault"), state: ThreeFaults.composed.args.state },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Provider paused")).toBeVisible();
		await expect(canvas.queryByText("Nothing waits or runs.")).toBeNull();
	},
});
/** After the issue clears, inspect the completed work in Activity. */
export const Recovered = meta.story({
	args: sections("recovered"),
	play: async ({ canvas, userEvent }) => {
		const outcomes = canvas.getByRole("list", { name: "Reviews by outcome" });
		const { left, top } = outcomes.getBoundingClientRect();
		await userEvent.click(canvas.getByText("Today", { selector: "button" }));
		await expect(
			canvas.getByRole("toolbar", { name: "Reviews by date" }).querySelectorAll("a"),
		).toHaveLength(1);
		await expect(
			canvas.getByRole("list", { name: "Reviews by outcome" }).getBoundingClientRect().left,
		).toBe(left);
		await expect(
			canvas.getByRole("list", { name: "Reviews by outcome" }).getBoundingClientRect().top,
		).toBe(top);
		await userEvent.click(canvas.getByText("30 days"));
		await expect(
			canvas.getByRole("toolbar", { name: "Reviews by date" }).querySelectorAll("a"),
		).toHaveLength(30);
		await userEvent.click(canvas.getByText("All time"));
		const reviews = canvas.getByRole<HTMLAnchorElement>("link", { name: "Reviews" });
		await expect(new URL(reviews.href).searchParams.has("from")).toBe(false);
		await expect(new URL(reviews.href).searchParams.has("to")).toBe(false);
		await expect(canvas.queryByText(/in the previous/u)).toBeNull();
		await userEvent.click(canvas.getByText("30 days"));
		await userEvent.click(canvas.getByText("7 days"));
		const delta = canvas.getByRole("button", { name: "Reviews, up 3" });
		await userEvent.hover(delta);
		await expect(await screen.findByText("7 in the previous 7 days")).toBeVisible();
		await userEvent.unhover(delta);
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 } } },
});
