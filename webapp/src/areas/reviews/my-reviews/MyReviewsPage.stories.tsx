import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import type { FollowedItemTrace, MyReview } from "@/api/types.gen";
import { reviewSteps } from "@/areas/reviews/admin/practice-reviews/review-step-fixtures";
import { ownItemTrace } from "@/areas/reviews/practice-trace/fixtures";
import { MyReviewsPage } from "./MyReviewsPage";

const { item, review } = ownItemTrace;
const row: MyReview = {
	reviewId: review.id,
	itemId: item.id,
	label: item.label,
	createdAt: review.createdAt,
	status: "COMPLETE",
};
const trace: FollowedItemTrace = {
	...ownItemTrace,
	live: { status: "COMPLETE", stopping: false, practices: [] },
};
const loading = { status: "loading" } as const;
const error = {
	status: "error",
	error: new Error("Unavailable"),
	onRetry: fn(),
	pending: false,
} as const;
const meta = preview.meta({
	component: MyReviewsPage,
	tags: ["autodocs"],
	args: {
		reviews: { status: "ready", data: { content: [row] } },
		selected: `${row.reviewId}/${row.itemId}`,
		onSelect: fn(),
		onPage: fn(),
		detail: { status: "ready", data: trace },
	},
});
export const Completed = meta.story({});
export const Loading = meta.story({ args: { reviews: loading } });
export const Unavailable = meta.story({ args: { reviews: error } });
export const Empty = meta.story({
	args: { reviews: { status: "ready", data: { content: [] } } },
});
export const Opening = meta.story({ args: { detail: loading } });
export const AccessEnded = meta.story({ args: { detail: error } });
export const Running = meta.story({
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				results: [],
				live: {
					...trace.live,
					status: "RUNNING",
					practices: [
						{ slug: "description", name: "Descriptive pull requests", status: "RUNNING" },
						{
							slug: "links",
							name: "Linked issues",
							status: "WITHHELD",
							reason: "CHECKS_PENDING",
						},
						{ slug: "changes", name: "Small changes", status: "READY" },
					],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Being reviewed now.")).toBeVisible();
		await expect(canvas.getByText(/needs the checks/u)).toBeVisible();
		await expect(canvas.queryByText("Met")).not.toBeInTheDocument();
	},
});
/** The steps come one after the other while the review runs. */
export const RunningWithSteps = meta.story({
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				results: [],
				live: {
					...trace.live,
					status: "RUNNING",
					practices: [
						{ slug: "names-linked-issue", name: "Name the linked issue", status: "RUNNING" },
						{
							slug: "says-how-to-verify",
							name: "Say how to verify the change",
							status: "RUNNING",
						},
					],
				},
			},
		},
		steps: { status: "ready", steps: reviewSteps },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Steps" })).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Steps" })).toHaveTextContent(
			/read-linked-issue/u,
		);
	},
});
export const NoObservation = meta.story({
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				results: [],
				live: {
					...trace.live,
					status: "PARTIAL",
					practices: [
						{
							slug: "description",
							name: "Descriptive pull requests",
							status: "WITHHELD",
							reason: "OUTSIDE_REVIEW_SCOPE",
						},
						{ slug: "links", name: "Linked issues", status: "FAILED", reason: "ERROR" },
						{ slug: "changes", name: "Small changes", status: "WITHHELD", reason: "BUDGET" },
						{
							slug: "tests",
							name: "Tests for changes",
							status: "WITHHELD",
							reason: "RESULT_WITHHELD",
						},
						{ slug: "docs", name: "Documentation", status: "WITHHELD", reason: "PRACTICE_STOPPED" },
						{
							slug: "handover",
							name: "Clear handover",
							status: "WITHHELD",
							reason: "CONSENT_WITHHELD",
						},
					],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Not reviewed: consent to read this work is missing. It says nothing about the work.",
			),
		).toBeVisible();
	},
});
export const FeedbackHeldBack = meta.story({
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				review: {
					...review,
					feedbackAfterReview: { work: "WORK_CHANGED", personal: "NOT_ENABLED" },
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/The work changed during the review/u)).toBeVisible();
		await expect(canvas.getByText("Personal feedback was turned off for this work.")).toBeVisible();
	},
});

export const Stopping = meta.story({
	args: {
		detail: {
			status: "ready",
			data: { ...trace, results: [], live: { ...trace.live, status: "RUNNING", stopping: true } },
		},
	},
});
export const EarlierReviews = meta.story({
	args: {
		earlierPage: true,
		selected: undefined,
		reviews: { status: "ready", data: { content: [row], nextCursor: "older" } },
	},
});
export const Interrupted = meta.story({ args: { stale: true } });
export const LinkedReview = meta.story({
	args: { reviews: { status: "ready", data: { content: [] } } },
});
export const RequestStatus = meta.story({
	args: {
		reviews: { status: "ready", data: { content: [] } },
		detail: {
			status: "ready",
			data: { ...trace, results: [], live: { ...trace.live, status: "RUNNING", practices: [] } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The review is running.")).toBeVisible();
		await expect(canvas.queryByText(/Observations appear/u)).not.toBeInTheDocument();
	},
});
