import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { SyncJob } from "@/api/types.gen";
import { hoursBefore, secondsAfter } from "@/stories/story-clock";

import { WorkspaceJobHistoryCard } from "./WorkspaceJobHistoryCard";

const succeeded: SyncJob = {
	id: 2,
	type: "RECONCILIATION",
	trigger: "SCHEDULED",
	status: "SUCCEEDED",
	cancelRequested: false,
	createdAt: hoursBefore(34),
	startedAt: hoursBefore(34),
	finishedAt: secondsAfter(hoursBefore(34), 270),
	itemsProcessed: 40,
	itemsTotal: 40,
};

/**
 * The card around a connection's sync history, the same on the GitHub, GitLab, Slack and Outline
 * pages. The table's own states live in `WorkspaceSyncJobsTable`; these stories show that the card keeps its
 * heading around each of them.
 */
const meta = preview.meta({
	component: WorkspaceJobHistoryCard,
	parameters: { layout: "padded" },
	args: { state: { status: "ready" }, jobs: [succeeded] },
	argTypes: { jobs: { control: false } },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText("Sync history");
		canvas.getByText("Succeeded");
	},
});

/** The heading stands while the rows load, and no job is claimed before the history arrives. */
export const Loading = meta.story({
	args: { jobs: [], state: { status: "loading" } },
	play: async ({ canvas }) => {
		canvas.getByText("Sync history");
		await expect(canvas.queryByText("No syncs yet")).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: /^Show details/u })).not.toBeInTheDocument();
	},
});

export const LoadFailed = meta.story({
	args: {
		jobs: [],
		state: { status: "error", pending: false, error: { status: 503 }, onRetry: fn() },
	},
	play: async ({ args, canvas }) => {
		canvas.getByText("Sync history");
		canvas.getByText("We could not load the sync history");
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledTimes(1);
	},
});

export const Empty = meta.story({
	args: { jobs: [] },
	play: async ({ canvas }) => {
		canvas.getByText("Sync history");
		canvas.getByText("No syncs yet");
	},
});
