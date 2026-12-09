import preview from "#.storybook/preview";

import type { SyncJob } from "@tumaet/hephaestus-sdk/generated/types.gen";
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
	parameters: { layout: "centered" },
	tags: ["autodocs"],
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
