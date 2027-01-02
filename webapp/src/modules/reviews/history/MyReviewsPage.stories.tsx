import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { FollowedItemTrace, MyReview, ReviewLive } from "@/api/types.gen";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { InlineLink } from "@/components/ui/inline-link";
import { unavailable } from "@/domain/items/token-fixtures";
import { ownItemTrace } from "@/mocks/fixtures/review-items";
import { expectNoPageOverflow } from "@/stories/reflow";
import { MyReviewsPage } from "./MyReviewsPage";

const { item, review } = ownItemTrace;
const row: MyReview = {
	reviewId: review.id,
	itemId: item.id,
	reference: item.reference,
	createdAt: review.createdAt,
	status: "COMPLETE",
};
const live: ReviewLive = { status: "COMPLETE", stopping: false, workflows: [], practices: [] };
const trace: FollowedItemTrace = {
	...ownItemTrace,
	runs: [],
	outcomes: [],
	live,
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
/** The answers of a review stand on its own page, so this page leads there. */
export const Completed = meta.story({
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				live: {
					...live,
					practices: [
						{ slug: "description", name: "Descriptive pull requests", status: "DONE" },
						{ slug: "links", name: "Linked issues", status: "DONE" },
					],
				},
			},
		},
		reviewLink: (
			<InlineLink tone="action" href="/review">
				Open review
			</InlineLink>
		),
		runs: (
			<InlineLink tone="action" href="/runs">
				See how the review ran
			</InlineLink>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^The review ran to the end\./u)).toBeVisible();
		await expect(canvas.getAllByText("Done")).toHaveLength(2);
		await expect(canvas.getByRole("link", { name: "Open review" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "See how the review ran" })).toBeVisible();
	},
});

const LONG_NAME =
	"Each rule about who may read the rows of orders, invoices and refunds stands in one place of the code";

/** A long name of a practice wraps on a phone, and the page does not scroll sideways. */
export const LongNameOnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				live: {
					...live,
					practices: [{ slug: "one-rule", name: LONG_NAME, status: "DONE" }],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: LONG_NAME })).toBeVisible();
		await expectNoPageOverflow();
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
				live: {
					...live,
					status: "RUNNING",
					workflows: [
						{ key: "description", name: "Description of the change", state: "ANSWERED" },
						{ key: "tests", name: "Tests and failure paths", state: "OPEN" },
						{
							key: "checks",
							name: "CI checks",
							state: "WITHHELD",
							reason: "CHECKS_PENDING",
						},
					],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		const workflows = within(canvas.getByRole("list", { name: "Workflows" }));
		await expect(workflows.getByText("Not answered yet")).toBeVisible();
		await expect(workflows.getByText(/needs the CI checks/u)).toBeVisible();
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
				live: { ...live, status: "FAILED", practices: [] },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"The review stopped before it finished. What it recorded up to then still stands.",
			),
		).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Feedback" })).not.toBeInTheDocument();
	},
});
/** Each workflow without an answer says why, and a reason that can be another person's names no cause. */
export const NoAnswer = meta.story({
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				live: {
					...live,
					status: "PARTIAL",
					workflows: [
						{
							key: "description",
							name: "Description of the change",
							state: "WITHHELD",
							reason: "OUTSIDE_REVIEW_SCOPE",
						},
						{ key: "tests", name: "Tests", state: "WITHHELD", reason: "WORKFLOW_FAILED" },
						{ key: "small", name: "Small changes", state: "ANSWERED", reason: "LIMIT" },
						{
							key: "handover",
							name: "Clear handover",
							state: "WITHHELD",
							reason: "ROLE_UNAVAILABLE",
						},
						{ key: "boards", name: "Readable boards", state: "WITHHELD", reason: "NEW_REASON" },
					],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		const workflows = within(canvas.getByRole("list", { name: "Workflows" }));
		await expect(workflows.getAllByText("No answer")).toHaveLength(4);
		await expect(workflows.getByText("Partly answered")).toBeVisible();
		await expect(
			workflows.getByText("It was not reviewed. This says nothing about the work."),
		).toBeVisible();
		// A newer server can know a reason that this page does not.
		await expect(workflows.getByText("The reason is unavailable.")).toBeVisible();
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
		await expect(canvas.getByText("Private feedback was turned off for this work.")).toBeVisible();
	},
});

export const Stopping = meta.story({
	args: {
		detail: {
			status: "ready",
			data: { ...trace, live: { ...live, status: "RUNNING", stopping: true } },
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
			data: { ...trace, live: { ...live, status: "RUNNING", practices: [] } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The review is running.")).toBeVisible();
		await expect(canvas.queryByText(/Checks appear/u)).not.toBeInTheDocument();
	},
});

/** Somebody asked for the review and then lost access to the work: nothing of the work is left. */
export const AccessToTheWorkLost = meta.story({
	args: {
		reviews: {
			status: "ready",
			data: { content: [{ ...row, reference: unavailable, status: "RUNNING" }] },
		},
		detail: {
			status: "ready",
			data: {
				...trace,
				item: { ...item, reference: unavailable },
				review: {
					...review,
					item: { ...item, reference: unavailable },
					status: "RUNNING",
					feedbackAfterReview: undefined,
				},
				events: [],
				live: null,
			},
		},
		reviewLink: (
			<InlineLink tone="action" href="/review">
				Open review
			</InlineLink>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The review is running.")).toBeVisible();
		await expect(canvas.getByText(/^You asked for this review\./u)).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "Open review" })).not.toBeInTheDocument();
	},
});

export const PrivateFeedbackFailed = meta.story({
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				review: {
					...trace.review,
					feedbackAfterReview: { work: "FEEDBACK", personal: "NOT_WRITTEN" },
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus posted feedback on the work.")).toBeVisible();
		await expect(
			canvas.getByText("Hephaestus could not write your private feedback."),
		).toBeVisible();
	},
});
