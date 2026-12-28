import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkReviewList } from "./WorkReviewList";

const meta = preview.meta({
	component: WorkReviewList,
	args: {
		state: {
			status: "ready",
			hasMore: false,
			reviews: [
				{
					itemId: "4001",
					reviewId: "10000000-0000-4000-8000-000000003001",
					label: "Outline: reading on small screens",
					status: "COMPLETE",
					at: new Date("2026-10-12T10:00:00Z"),
					results: [
						{ id: "20001", practiceName: "Explain why you chose the method", outcome: "MET" },
						{
							id: "20002",
							practiceName: "Document the limits of the method",
							outcome: "COULD_NOT_DETERMINE",
						},
					],
				},
			],
		},
		reviewLink: ({ label }) => <a href="#review">{label}</a>,
		allReviews: <a href="#reviews">All reviews of your work</a>,
	},
});

export const DocumentReviews = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Outline: reading on small screens" }),
		).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Practice outcomes" })).toBeVisible();
		await expect(canvas.getByText("Explain why you chose the method")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", reviews: [], hasMore: false } },
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const ReadFailed = meta.story({
	args: {
		state: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
	},
});
