import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { FollowedItemTrace, MyReview } from "@/api/types.gen";
import { ownItemTrace } from "@/areas/reviews/runs/trace/fixtures";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { InlineLink } from "@/components/ui/inline-link";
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
/**
 * A review that ran to the end says what it found: how many checks it recorded, the sentence of
 * each check, and the findings of a check that has some.
 */
export const Completed = meta.story({
	args: {
		runs: (
			<InlineLink tone="action" href="/runs">
				See how the review ran
			</InlineLink>
		),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The review ran to the end. It has 3 checks for you to read."),
		).toBeVisible();
		await expect(canvas.getByText("Two controllers query the database directly")).toBeVisible();
		const findings = canvas.getByRole("list", { name: "Findings of Thin controllers" });
		await expect(within(findings).getAllByRole("listitem")).toHaveLength(2);
		await expect(within(findings).getByText("OrderController builds its own SQL")).toBeVisible();
		// A check without a finding has no empty list.
		await expect(canvas.getAllByRole("list", { name: /^Findings of/u })).toHaveLength(1);
		await expect(canvas.getByRole("link", { name: "See how the review ran" })).toBeVisible();
	},
});

/** One check: the sentence counts one. */
export const OneCheck = meta.story({
	args: { detail: { status: "ready", data: { ...trace, checks: trace.checks.slice(0, 1) } } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The review ran to the end. It has 1 check for you to read."),
		).toBeVisible();
	},
});

const LONG_SENTENCE =
	"The controllers of orders, invoices and refunds each build their own query, format the rows for the export and decide which columns a role may read, so one rule about access now has three homes";

/** Long sentences of a check and its findings wrap on a phone, and the page does not scroll sideways. */
export const LongSentencesOnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				checks: trace.checks.map((check) => ({
					...check,
					summary: LONG_SENTENCE,
					problems: check.problems.map((finding) => ({ ...finding, summary: LONG_SENTENCE })),
				})),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(LONG_SENTENCE).length).toBeGreaterThan(3);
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
				checks: [],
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
				checks: [],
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
		await expect(canvas.getByText("There is no check to show.")).toBeVisible();
		await expect(canvas.queryByText(/Not met/u)).not.toBeInTheDocument();
		await expect(canvas.queryByRole("heading", { name: "Feedback" })).not.toBeInTheDocument();
	},
});
export const NoCheck = meta.story({
	args: {
		detail: {
			status: "ready",
			data: {
				...trace,
				checks: [],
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
							reason: "CHECK_WITHHELD",
						},
						{ slug: "docs", name: "Documentation", status: "WITHHELD", reason: "PRACTICE_STOPPED" },
						{
							slug: "handover",
							name: "Clear handover",
							status: "WITHHELD",
							reason: "ROLE_UNAVAILABLE",
						},
						{
							slug: "boards",
							name: "Readable boards",
							status: "WITHHELD",
							reason: "item_capability_unsupported",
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
		// Only the practice that an admin has to repair says that somebody has to act.
		await expect(canvas.getAllByText("Withheld", { exact: true })).toHaveLength(5);
		const act = canvas.getByText("Withheld, needs action");
		await expect(act.closest("li")).toHaveTextContent(/Readable boards.*Ask a workspace admin/u);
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
			data: { ...trace, checks: [], live: { ...trace.live, status: "RUNNING", stopping: true } },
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
			data: { ...trace, checks: [], live: { ...trace.live, status: "RUNNING", practices: [] } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The review is running.")).toBeVisible();
		await expect(canvas.queryByText(/Checks appear/u)).not.toBeInTheDocument();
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
