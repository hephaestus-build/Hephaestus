import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { STORY_NOW } from "@/stories/story-clock";
import { SelectedWork } from "./SelectedWork";

const meta = preview.meta({
	component: SelectedWork,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "orbit",
		title: "Today",
		now: new Date(STORY_NOW),
		search: { liveOnly: true },
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});
export const Empty = meta.story({
	args: { state: { status: "ready", reviews: [], total: 0 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No reviews in this selection")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
