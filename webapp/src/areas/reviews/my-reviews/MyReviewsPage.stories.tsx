import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import type { FollowedItemTrace, MyReview } from "@/api/types.gen";
import {
	callDetails,
	callJournal,
	reviewCall,
	reviewCalls,
} from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";
import { ownItemTrace } from "@/areas/reviews/practice-trace/fixtures";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { MyReviewsPage } from "./MyReviewsPage";

const { item, review } = ownItemTrace;
const row: MyReview = {
	reviewId: review.id,
	itemId: item.id,
	reference: item.reference,
	createdAt: review.createdAt,
	status: "COMPLETE",
};
const trace: FollowedItemTrace = {
	...ownItemTrace,
	runs: [],
	outcomes: [],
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
		back: <PageBackLink onClick={fn()}>Back to Work</PageBackLink>,
		reviews: { status: "ready", data: { content: [row] } },
		selected: `${row.reviewId}/${row.itemId}`,
		onSelect: fn(),
		onPage: fn(),
		detail: { status: "ready", data: trace },
	},
});
export const Completed = meta.story({
	args: { runs: <a href="/runs">Open Run</a> },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Open Run" })).toBeVisible();
	},
});
/** The title takes the width beside the state, so a usual title keeps to one line. */
export const Closed = meta.story({
	args: { selected: undefined },
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("button", { expanded: false });
		const time = trigger.querySelector("time");
		await expect(time?.parentElement?.clientWidth).toBeGreaterThan(trigger.clientWidth / 2);
	},
});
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
/** A review that stopped says so about the review, and shows no result it did not record. */
export const Failed = meta.story({
	args: {
		reviews: { status: "ready", data: { content: [{ ...row, status: "FAILED" }] } },
		detail: {
			status: "ready",
			data: {
				...trace,
				review: { ...review, feedbackAfterReview: { work: "NO_FEEDBACK" } },
				results: [],
				live: { ...trace.live, status: "FAILED", practices: [] },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"The review stopped before it finished. What it recorded up to then still stands.",
			),
		).toBeVisible();
		await expect(canvas.getByText("There is no observation to show.")).toBeVisible();
		await expect(canvas.queryByText(/Not met/u)).not.toBeInTheDocument();
		await expect(canvas.queryByRole("heading", { name: "Feedback" })).not.toBeInTheDocument();
	},
});
/** The page lists calls while the review is still running. */
export const RunningWithCalls = meta.story({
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
		calls: {
			status: "ready",
			journal: callJournal(
				trace.review.id,
				reviewCalls.map((call) => ({
					...call,
					contentState: "HIDDEN",
					modelName: null,
					attempt: null,
					modelCalls: null,
					inputTokens: null,
					cachedTokens: null,
					outputTokens: null,
					refusedAnswers: null,
				})),
			),
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("heading", { name: "Review calls" })).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Review calls" })).toHaveTextContent(
			/Check issue link/u,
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
							reason: "ROLE_UNAVAILABLE",
						},
					],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("It was not reviewed. This says nothing about the work."),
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

export const FeedbackWritingFailed = meta.story({
	args: {
		detail: {
			status: "ready",
			data: { ...trace, live: { ...trace.live, feedbackWriting: "FAILED" } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No feedback was written for this review.")).toBeVisible();
	},
});

export const PersonalFeedbackFailed = meta.story({
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				review: {
					...trace.review,
					feedbackAfterReview: { work: "FEEDBACK", personal: "NOT_WRITTEN" },
				},
				live: { ...trace.live, feedbackWriting: "FAILED" },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus posted feedback on the work.")).toBeVisible();
		await expect(
			canvas.getByText("Hephaestus could not write your personal feedback."),
		).toBeVisible();
	},
});

const privateCall = reviewCall("Write practice page feedback");
export const OwnFeedbackCall = meta.story({
	args: {
		calls: { status: "ready", journal: callJournal(trace.review.id, [privateCall]) },
		callDetail: {
			selected: privateCall.id,
			onSelect: fn(),
			state: { status: "ready", call: callDetails(privateCall) },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("button", { name: "Call details for Write practice page feedback" }),
		).toBeVisible();
	},
});
