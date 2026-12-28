import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { STORY_NOW } from "@/stories/story-clock";
import { MyReviewsPage } from "./MyReviewsPage";

const meta = preview.meta({
	component: MyReviewsPage,
	args: {
		reviews: {
			status: "ready",
			data: {
				content: [
					{
						reviewId: "review-paging",
						itemId: "219",
						label: "#219 Page the dashboard query",
						status: "COMPLETE",
						createdAt: new Date(STORY_NOW),
					},
					{
						reviewId: "review-metrics",
						itemId: "223",
						label: "#223 Export queue depth as a metric",
						status: "RUNNING",
						createdAt: new Date(STORY_NOW),
					},
				],
				nextCursor: "earlier",
			},
		},
		onPage: fn(),
		reviewLink: () => <a href="/w/orbit/reviews/review-paging" />,
	},
});

export const Reviewed = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Earlier reviews" }));
		await expect(args.onPage).toHaveBeenCalledWith("earlier");
	},
});
export const Loading = meta.story({ args: { reviews: { status: "loading" } } });
export const Empty = meta.story({ args: { reviews: { status: "ready", data: { content: [] } } } });
export const Unavailable = meta.story({
	args: {
		reviews: {
			status: "error",
			error: new Error("Reviews unavailable"),
			pending: false,
			onRetry: fn(),
		},
	},
});
