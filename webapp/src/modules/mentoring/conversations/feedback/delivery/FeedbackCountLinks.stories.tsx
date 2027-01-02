import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { listOpenedBy } from "@/test/detail-stack";
import { FeedbackCountLinks } from "./FeedbackCountLinks";

const reviewId = "11111111-1111-1111-1111-111111111111";
const meta = preview.meta({
	component: FeedbackCountLinks,
	args: { workspaceSlug: "demo" },
});

/** The count opens the Feedback tab at exactly this review's feedback, and carries its mark. */
export const FeedbackCountOpensItsFeedback = meta.story({
	args: { review: { id: reviewId, feedback: { delivered: 2 } } },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: "2 delivered" });
		const opened = listOpenedBy(link);
		await expect(opened.list).toBe("feedback");
		await expect(opened.search).toMatchObject({ reviewId });
		await expect(link.parentElement?.querySelector("svg[aria-hidden]")).not.toBeNull();
	},
});

export const NoFeedback = meta.story({
	args: { review: { id: reviewId, feedback: { delivered: 0 } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("None on the work")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
