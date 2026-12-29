import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { reviewActivity } from "@/stories/team-roster-fixtures";
import { ReviewCoverage } from "./ReviewCoverage";

const meta = preview.meta({
	component: ReviewCoverage,
	args: { workspaceSlug: "orbit", state: { status: "ready", members: reviewActivity } },
});
export const NoReviews = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /No reviews in this period/u }));
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
});
export const AllReviewed = meta.story({
	args: {
		state: {
			status: "ready",
			members: reviewActivity.filter((member) => member.reviews.length > 0),
		},
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ReadFailed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false } },
});
