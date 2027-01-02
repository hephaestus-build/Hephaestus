import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { RunSummary } from "@/api/types.gen";
import { minutesBefore } from "@/stories/story-clock";
import { WorkflowRuns } from "./WorkflowRunsPage";

const rows = [
	{
		run: "00000000-0000-4000-8000-000000000001",
		reviewId: "00000000-0000-4000-8000-000000000002",
		kind: "test",
		state: "running",
		queuedAt: minutesBefore(2),
		lastProgressAt: minutesBefore(1),
	},
	{
		run: "00000000-0000-4000-8000-000000000003",
		reviewId: "00000000-0000-4000-8000-000000000004",
		kind: "review",
		workflow: "explain-the-change",
		state: "finished",
		queuedAt: minutesBefore(5),
		lastProgressAt: minutesBefore(4),
		endedAt: minutesBefore(4),
		costUsd: 0.03,
	},
] satisfies RunSummary[];

const meta = preview.meta({
	component: WorkflowRuns,
	parameters: { layout: "padded" },
	args: { workspaceSlug: "acme", rows, total: rows.length },
});

export const ReviewsAndTests = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Review" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Test" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open Run" })).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { rows: [], total: 0 },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No runs yet.")).toBeVisible();
	},
});

export const EmptyPage = meta.story({
	args: { rows: [], total: 25 },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No runs on this page.")).toBeVisible();
	},
});
