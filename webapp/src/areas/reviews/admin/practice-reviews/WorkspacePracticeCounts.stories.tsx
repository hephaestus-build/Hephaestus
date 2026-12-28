import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { readyReviewOverview, reviewOverviewScope, workspacePractices } from "./fixtures";
import { WorkspacePracticeCounts } from "./WorkspacePracticeCounts";

const meta = preview.meta({
	component: WorkspacePracticeCounts,
	decorators: [withStandardPage],
	args: {
		state: { status: "loading" },
		workspaceSlug: "acme",
		scope: reviewOverviewScope,
		practices: workspacePractices,
		range: "30d",
		feedbackSupported: true,
	},
});

export const Loading = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Practices by priority" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const LinkedCounts = meta.story({
	args: { state: readyReviewOverview() },
	play: async ({ canvas }) => {
		const row = within(canvas.getByRole("row", { name: /Thin controllers/u }));
		await expect(row.getByRole("link", { name: "18 met" })).toHaveAttribute(
			"href",
			expect.stringContaining("outcome=MET"),
		);
		await expect(row.getByRole("link", { name: "7 of 10 feedback delivered" })).toBeVisible();
	},
});
