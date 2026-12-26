import { fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { profileReviews } from "@/stories/profile-reviews-story-mock-data";
import {
	expectNoPageOverflow,
	expectReachableControls,
	expectReachableRowOpeners,
	expectTableFitsItsScroller,
	expectReachableInlineLinks,
} from "@/stories/reflow";

import { ReviewsTable } from "./ReviewsTable";

const meta = preview.meta({
	component: ReviewsTable,
	tags: ["autodocs"],
	args: {
		reviews: profileReviews,
		filtered: false,
		onOpenReview: fn(),
		onReviewNow: fn(),
		onTrack: fn(),
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const table = canvas.getByRole("table", { name: "Reviews of your work" });
		await expectTableFitsItsScroller(table);
		const reviews = within(table);
		await expectReachableRowOpeners(
			reviews.getAllByRole("button", { name: /^See the reviewed practices/u }),
		);
		await expectReachableControls(
			reviews.getAllByRole("button", { name: /^(?:Request another review|Track this work)/u }),
		);
		await expectReachableInlineLinks(reviews.getAllByRole("link", { name: /opens in a new tab/u }));
	},
});

export const FeedbackNotWritten = meta.story({
	args: {
		reviews: profileReviews.slice(0, 1).map((row) => ({
			...row,
			review: { ...row.review, feedbackAfterReview: { work: "FEEDBACK", personal: "NOT_WRITTEN" } },
		})),
	},
});
