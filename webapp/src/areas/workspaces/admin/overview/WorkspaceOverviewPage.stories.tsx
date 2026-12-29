import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkspaceSetupSummary } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary";
import {
	CompletedOverview,
	Onboarding,
} from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary.stories";
import { withStandardPage } from "@/stories/decorators";
import { monthlyBudget, type Phase } from "@/stories/overview-activity-fixtures";
import { reviewSections } from "@/stories/workspace-overview-sections";
import { healthy } from "./overview-fixtures";
import { WorkspaceOverviewPage } from "./WorkspaceOverviewPage";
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
	const { state } = setup;
	const first = phase === "first";
	return {
		...reviewSections(phase),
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
	};
}

/** Read each operation in place. Open a review from its work or follow a chart to the records for that day. */
export const FullOverview = meta.story({
	args: { ...sections("busy") },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText("Setup complete")).toBeNull();
		await expect(canvas.getByText("63")).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Results by practice" })).toBeVisible();
		const failures = canvas.getByRole<HTMLAnchorElement>("link", { name: /failed/u });
		await expect(new URL(failures.href).searchParams.get("status")).toContain("FAILED");
		await userEvent.click(canvas.getByRole("button", { name: /Waiting/u }));
		await expect(canvas.getByText("Lee Park")).toBeVisible();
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
	},
});
/** Setup is complete. There is history, but no work in progress. */
export const ReadyAndIdle = meta.story({
	args: sections("quiet"),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing running or queued")).toBeVisible();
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
		await expect(canvas.getByText(/Paused/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^Budget for/u })).toHaveAttribute(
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
		await expect(canvas.queryByText("Nothing running or queued")).toBeNull();
	},
});
/** After the issue clears, inspect the completed work in Activity. */
export const Recovered = meta.story({
	args: sections("recovered"),
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByText(/ before/u).length).toBeGreaterThan(0);
		await userEvent.click(canvas.getByText("All time"));
		const complete = canvas.getByRole<HTMLAnchorElement>("link", { name: /complete/u });
		await expect(new URL(complete.href).searchParams.has("from")).toBe(false);
		await expect(new URL(complete.href).searchParams.has("to")).toBe(false);
		await expect(canvas.queryByText(/ before/u)).toBeNull();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 } } },
});
