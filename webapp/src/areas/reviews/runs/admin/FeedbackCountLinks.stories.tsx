import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { listOpenedBy } from "@/test/detail-stack";
import { FeedbackCountLinks } from "./FeedbackCountLinks";

const reviewId = "11111111-1111-1111-1111-111111111111";
const meta = preview.meta({
	component: FeedbackCountLinks,
	args: { workspaceSlug: "demo" },
});

/**
 * The review's feedback counts open the Feedback tab at exactly this review's feedback in that
 * delivery family. Each count carries its family's mark.
 */
export const FeedbackCountsOpenTheirFeedback = meta.story({
	args: {
		review: {
			id: reviewId,
			feedback: {
				ready: 0,
				delivered: 2,
				unconfirmed: 0,
				withheld: 1,
				rejected: 1,
				replaced: 0,
				failed: 0,
			},
		},
	},
	play: async ({ canvas }) => {
		for (const [name, state] of [
			["2 delivered", "DELIVERED"],
			["2 withheld", ["WITHHELD", "REJECTED", "REPLACED"]],
		] as const) {
			const link = canvas.getByRole("link", { name });
			const opened = listOpenedBy(link);
			await expect(opened.list).toBe("feedback");
			await expect(opened.search).toMatchObject({ reviewId, state });
			await expect(link.parentElement?.querySelector("svg[aria-hidden]")).not.toBeNull();
		}
	},
});

export const NoFeedback = meta.story({
	args: {
		review: {
			id: reviewId,
			feedback: {
				ready: 0,
				delivered: 0,
				unconfirmed: 0,
				withheld: 0,
				rejected: 0,
				replaced: 0,
				failed: 0,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("None available")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
