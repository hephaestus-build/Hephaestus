import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { conversation, document, pullRequest } from "@/stories/practice-profile-story-mock-data";
import { expectNoPageOverflow, expectTargetSize } from "@/stories/reflow";
import { inStoryYear } from "@/stories/story-clock";

import { PRACTICE_PROFILE_INTRO, PracticeProfilePageHeader } from "./PracticeProfilePageHeader";

const meta = preview.meta({
	component: PracticeProfilePageHeader,
	parameters: { layout: "padded" },
	args: {
		latestReview: {
			reviewId: "5d1e2a3b-0000-4000-8000-000000000909",
			at: inStoryYear("09-09T14:10"),
			item: conversation("#releases"),
			status: "COMPLETE",
			feedbackAfterReview: null,
			progress: null,
		},
		standing: <p>Standing summary</p>,
		loading: false,
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Practices");
		await expect(canvas.getByText("9 September, 2:10 pm")).toBeVisible();

		// The chip is one control, and the level it opens is an address.
		const chip = canvas.getByRole("link", { name: /^Latest review/u });
		await expectTargetSize(chip);
		await expect(chip).toHaveAttribute("href", expect.stringContaining("reviews:all"));
	},
});

export const NothingReviewedYet = meta.story({
	args: { latestReview: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No review recorded yet")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /review/iu })).toBeNull();
	},
});

/**
 * A work label longer than the chip is cut at the chip's edge rather than widening the page; the
 * link still carries all of it.
 */
export const LongWorkLabel = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	args: {
		latestReview: {
			reviewId: "5d1e2a3b-0000-4000-8000-000000000909",
			at: inStoryYear("09-09T14:10"),
			item: document(1, "Queue retry policy for the notification pipeline of the course platform"),
			status: "COMPLETE",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		const cut = canvas.getByText("after");
		await expect(cut).toHaveTextContent(/^after Queue retry policy/u);
		await expect(cut.scrollWidth).toBeGreaterThan(cut.clientWidth);
		await expectNoPageOverflow();
	},
});

/** A review is being run now, and the chip says so in words. */
export const ReviewInProgress = meta.story({
	args: {
		latestReview: {
			reviewId: "5d1e2a3b-0000-4000-8000-000000000927",
			at: inStoryYear("09-27T09:20"),
			item: pullRequest(905),
			status: "RUNNING",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Review running/u })).toBeVisible();
		await expect(canvas.getByText(/#905/u)).toBeVisible();
	},
});

/** A review that stopped before it finished says so about the work, not about the machinery. */
export const LatestReviewFailed = meta.story({
	args: {
		latestReview: {
			reviewId: "5d1e2a3b-0000-4000-8000-000000000925",
			at: inStoryYear("09-25T11:13"),
			item: pullRequest(890),
			status: "FAILED",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("stopped before it finished")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^Latest review/u })).toBeVisible();
	},
});

/** The title, the introduction and who reads an answer stand while the chip waits. */
export const Loading = meta.story({
	args: { loading: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Practices");
		await expect(canvas.getByText(PRACTICE_PROFILE_INTRO)).toBeVisible();
		await expect(canvas.queryByText("No review recorded yet")).toBeNull();
	},
});
/** A rating saves at once, so the page says who reads an answer before the reader gives one. */
export const SaysWhoReadsAnAnswer = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/Your workspace admins can read your new answers to feedback\./u),
		).toBeVisible();
	},
});

export const RunningBesideLatestReview = meta.story({
	args: {
		attempt: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000102",
			at: inStoryYear("09-10T14:10"),
			item: pullRequest(12),
			status: "RUNNING",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Latest review/u })).toBeVisible();
		await expect(canvas.getByText("Review running")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /Review running/u })).toBeNull();
	},
});

export const FirstReviewStopped = meta.story({
	args: {
		latestReview: undefined,
		attempt: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000102",
			at: inStoryYear("09-09T14:10"),
			item: pullRequest(12),
			status: "FAILED",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review failed")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /Review failed/u })).toBeNull();
	},
});

/**
 * A first review that has recorded nothing yet: the chip says it is under way, and is no link,
 * because the reviews of the reader's work list a review once it records something.
 */
export const FirstReviewRunning = meta.story({
	args: {
		latestReview: undefined,
		attempt: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000102",
			at: inStoryYear("09-09T14:10"),
			item: pullRequest(12),
			status: "RUNNING",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review running")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /Review running/u })).toBeNull();
		await expect(canvas.queryByText("No review recorded yet")).toBeNull();
	},
});

/** A first review between attempts: the chip says it continues, and how far it got. */
export const FirstReviewContinuing = meta.story({
	args: {
		latestReview: undefined,
		attempt: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000103",
			at: inStoryYear("09-09T14:10"),
			item: pullRequest(12),
			status: "QUEUED",
			feedbackAfterReview: null,
			progress: {
				practicesEnded: 76,
				practicesTotal: 200,
				continuing: true,
				stage: "CONTINUING",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review continuing")).toBeVisible();
		await expect(canvas.getByText("76 of 200 practices finished")).toBeVisible();
		await expect(canvas.queryByText("Review waiting")).toBeNull();
	},
});

/** At 320 px the work of the chip takes the row under its title, without widening the page. */
export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const title = canvas.getByText("Latest review");
		const work = canvas.getByText("after");
		await expect(title.getBoundingClientRect().height).toBeLessThanOrEqual(18);
		await expect(work.scrollWidth).toBeLessThanOrEqual(work.clientWidth);
		await expect(work.getBoundingClientRect().top).toBeGreaterThan(
			title.getBoundingClientRect().top,
		);
	},
});

export const FeedbackNotWritten = meta.story({
	args: {
		latestReview: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000102",
			at: inStoryYear("09-10T14:10"),
			item: pullRequest(12),
			status: "COMPLETE",
			progress: null,
			feedbackAfterReview: { work: "NOT_WRITTEN" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review complete, feedback not written")).toBeVisible();
		await expectNoPageOverflow();
	},
});
