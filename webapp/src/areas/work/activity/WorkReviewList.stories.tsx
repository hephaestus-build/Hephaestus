import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { documentAttempts, documentReview, reviewedWork } from "@/stories/reviewed-work";

import { ReviewAttempts, WorkReviewList, WorkReviewsPage } from "./WorkReviewList";

const meta = preview.meta({
	component: WorkReviewList,
	args: {
		state: {
			status: "ready",

			reviews: [documentReview],
		},
		reviewLink: () => <a href="#review" />,
		feedbackLink: () => <a href="#feedback" />,
		allReviews: <a href="#reviews" />,
		history: () => (
			<ReviewAttempts
				state={{
					status: "ready",
					reviews: documentAttempts,
				}}
				reviewLink={(row) => <a href={`#${row.reviewId}`} />}
			/>
		),
	},
});

export const DocumentReviews = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("link", { name: "Outline: reading on small screens" }),
		).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Practice outcomes" })).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: /Feedback on the practice page/u }),
		).toHaveAttribute("href", "#feedback");
		await userEvent.click(canvas.getByRole("button", { name: "2 results" }));
		await expect(canvas.getByText("Explain why you chose the method")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "2 reviews" }));
		await expect(canvas.getByRole("list", { name: "Reviews of this work" })).toHaveTextContent(
			"Failed",
		);
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", reviews: [] } },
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

export const LatestReviews = meta.story({
	args: { state: { status: "ready", reviews: reviewedWork } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Waiting")).toBeVisible();
		await expect(canvas.getByText("Failed")).toBeVisible();
		await expect(canvas.getByText("Completed")).toBeVisible();
	},
});

export const WithoutCode = meta.story({
	parameters: { layout: "fullscreen" },
	render: (args) => (
		<WorkReviewsPage>
			<WorkReviewList {...args} />
		</WorkReviewsPage>
	),
	args: {
		state: {
			status: "ready",
			reviews: [
				{
					...documentReview,
					itemId: "4004",
					reviewId: "10000000-0000-4000-8000-000000003004",
					item: {
						id: "4004",
						kind: "chat.thread",
						label: "When should we invite participants?",
						container: "#research",
						title: "When should we invite participants?",
					},
					createdAt: new Date("2026-10-12T13:10:00Z"),
					status: "QUEUED",
					attempts: 1,
					results: [],
					feedback: [],
				},
				documentReview,
				{
					...documentReview,
					itemId: "4005",
					reviewId: "10000000-0000-4000-8000-000000003005",
					item: { id: "4005", kind: "design.board", label: "Consent form on a phone" },
					createdAt: new Date("2026-10-11T09:30:00Z"),
					attempts: 1,
					results: [
						{
							id: "30000000-0000-4000-8000-000000020003",
							practice: "Label the next step",
							outcome: "NOT_MET",
						},
					],
					feedback: [],
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Work" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Consent form on a phone" })).toBeVisible();
		await expect(canvas.queryByText(/pull request/iu)).not.toBeInTheDocument();
	},
});
