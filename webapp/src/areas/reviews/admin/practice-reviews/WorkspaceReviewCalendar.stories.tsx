import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { reviewOverviewScope } from "./fixtures";
import { WorkspaceReviewCalendar } from "./WorkspaceReviewCalendar";

const meta = preview.meta({
	component: WorkspaceReviewCalendar,
	decorators: [withStandardPage],
	args: {
		state: { status: "loading" },
		previous: { status: "none" },
		previousName: "the previous 30 days",
		scope: reviewOverviewScope,
		workspaceSlug: "acme",
	},
});

export const Loading = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Review activity by date" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});
