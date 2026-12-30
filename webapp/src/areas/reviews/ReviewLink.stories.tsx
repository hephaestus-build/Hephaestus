import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ReviewLink } from "./ReviewLink";

const reviewId = "11111111-1111-4111-8111-111111111111";
const meta = preview.meta({
	component: ReviewLink,
	args: { workspaceSlug: "aet", reviewId, children: "Open review" },
});
export const Personal = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Open review" })).toHaveAttribute(
			"href",
			`/w/aet/reviews/${reviewId}`,
		);
	},
});
export const Workspace = meta.story({
	args: { view: "workspace" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Open review" })).toHaveAttribute(
			"href",
			`/w/aet/reviews/${reviewId}?view=workspace`,
		);
	},
});
