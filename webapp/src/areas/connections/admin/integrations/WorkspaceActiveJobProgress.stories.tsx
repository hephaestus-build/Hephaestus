import { expect } from "storybook/test";

import preview from "#.storybook/preview";

import type { SyncJob } from "@/api/types.gen";
import { minutesBefore } from "@/stories/story-clock";

import { WorkspaceActiveJobProgress } from "./WorkspaceActiveJobProgress";

const base: SyncJob = {
	id: 1,
	type: "RECONCILIATION",
	trigger: "MANUAL",
	status: "RUNNING",
	cancelRequested: false,
	createdAt: minutesBefore(5),
};

/**
 * Live progress for the currently running job. With a known, positive `itemsTotal` it renders a
 * determinate bar with an accessible value text; otherwise it degrades to an indeterminate spinner
 * labelled with the current phase (or the job type). Renders nothing when there is no active job.
 */
const meta = preview.meta({
	component: WorkspaceActiveJobProgress,
	args: { entry: { kind: "GITHUB" } },
	parameters: { layout: "centered" },
});

/** No active job — the component renders nothing rather than an empty bar. */
export const NoActiveJob = meta.story({ args: { job: null } });

/** A known total drives a determinate bar with an accessible "X of Y records" value text. */
export const DeterminateProgress = meta.story({
	args: { job: { ...base, itemsProcessed: 4, itemsTotal: 12 } },
});

/** Unknown total — falls back to the indeterminate spinner labelled with the current phase. */
export const IndeterminateWithStep = meta.story({
	args: { job: { ...base, progress: { currentStep: "pull-requests" } } },
});

/** No phase either — the spinner is labelled with the humanised job type. */
export const IndeterminateNoStep = meta.story({
	args: { job: { ...base, type: "BACKFILL" } },
});

/** A total of 0 must not render a 0/0 "complete" bar — it stays indeterminate. */
export const ZeroTotal = meta.story({
	args: { job: { ...base, itemsProcessed: 0, itemsTotal: 0 } },
});

/** The server stopped during the sync. Nothing moves until a server continues it, so there is no bar and no spinner. */
export const WaitingToContinue = meta.story({
	args: {
		job: {
			...base,
			status: "PENDING",
			startedAt: minutesBefore(5),
			itemsProcessed: 4,
			itemsTotal: 12,
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Reconciliation stopped and will continue by itself."),
		).toBeVisible();
		await expect(canvas.queryByRole("progressbar")).not.toBeInTheDocument();
	},
});

/** A long phase label truncates rather than pushing the layout. */
export const LongStep = meta.story({
	args: {
		job: {
			...base,
			progress: {
				currentStep:
					"reconciling pull-request review threads for octocat/an-extremely-long-repository-name",
			},
		},
	},
});

export const GitLabSync = meta.story({
	args: {
		entry: { kind: "GITLAB" },
		job: { ...base, progress: { phase: "pullRequests" }, itemsTotal: 12 },
	},
	play: async ({ canvas }) => {
		canvas.getByText("Merge requests");
		await expect(canvas.queryByRole("progressbar")).toBeNull();
	},
});
export const Queued = meta.story({
	args: { job: { ...base, status: "PENDING" } },
	play: async ({ canvas }) => {
		canvas.getByText("Reconciliation queued");
	},
});
