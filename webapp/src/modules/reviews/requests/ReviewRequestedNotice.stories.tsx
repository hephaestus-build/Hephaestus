import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { ReviewLink } from "@/components/patterns/details/ReviewLink";

import { ReviewRequestedNotice } from "./ReviewRequestedNotice";

const REQUESTED_ID = "0f2b7c1e-9a3d-4c5b-8e1f-2d6a7b8c9d01";

// The way to an accepted request's review, which outlives the toast that announced it.
const meta = preview.meta({
	component: ReviewRequestedNotice,
	parameters: { layout: "padded" },
	args: {
		review: <ReviewLink workspaceSlug="acme" reviewId={REQUESTED_ID} />,
	},
	argTypes: { review: { control: false } },
});

export const OpensTheRequestedReview = meta.story({
	play: async ({ canvas }) => {
		const note = within(canvas.getByRole("note"));
		await expect(note.getByText("Review requested")).toBeVisible();
		await expect(note.getByRole("link", { name: "View requested review" })).toHaveAttribute(
			"href",
			expect.stringContaining(REQUESTED_ID),
		);
		// Accepted is not started: the new review's own level says whether it is queued or running.
		await expect(note.queryByText(/running|queued|started/iu)).toBeNull();
		// The toast announced it; a second live region would say it again.
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
});
