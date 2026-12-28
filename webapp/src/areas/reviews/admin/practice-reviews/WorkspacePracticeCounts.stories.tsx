import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { reviewOverviewScope, workspacePractices } from "./fixtures";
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
