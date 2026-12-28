import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { settledPopup } from "@/stories/overlay";
import { conversation, document, pullRequest } from "@/stories/practice-profile-story-mock-data";
import { expectNoPageOverflow, expectTargetSize } from "@/stories/reflow";
import { inStoryYear } from "@/stories/story-clock";

import { PracticeProfilePageHeader, PROFILE_AUDIENCE } from "./PracticeProfilePageHeader";

/** The ring's legend. */
const LEGEND = "Practices by standing";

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
		counts: { STRENGTH: 7, MIXED: 3, DEVELOPING: 2, NO_OPPORTUNITY: 1, NOT_OBSERVED: 3 },
		practiceCount: 16,
		groupCount: 5,
		loading: false,
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Practices");
		await expect(canvas.getByText("9 September, 2:10 pm")).toBeVisible();
		await expect(canvas.getByText("16 practices in 5 groups")).toBeVisible();

		// Every standing with a count is listed, in the registry's order: what needs attention first,
		// the same order the ring draws its arcs and the tables sort by.
		const items = within(canvas.getByRole("list", { name: LEGEND })).getAllByRole("listitem");
		await expect(items.map((item) => item.textContent)).toEqual([
			"2Needs attention",
			"3Mixed feedback",
			"7Going well",
			// "Nothing to report yet" and "Not reviewed" count as one.
			"4No standing yet",
		]);

		// The chip is one control, and the level it opens is an address.
		const chip = canvas.getByRole("link", { name: /^Latest review/u });
		await expectTargetSize(chip);
		await expect(chip).toHaveAttribute("href", expect.stringContaining("reviews:all"));

		// One destination, and the card is all of it: the words are the keyboard path and their
		// pseudo-element covers the card for the pointer. The level it opens is an address.
		await expect(canvas.getByRole("link", { name: "See all practice groups" })).toHaveAttribute(
			"href",
			expect.stringContaining("practice-groups:all"),
		);
	},
});

/** A standing at zero drops out of the legend rather than reading "0 Needs attention". */
export const SomeStandingsAbsent = meta.story({
	args: {
		counts: { STRENGTH: 9, MIXED: 0, DEVELOPING: 0, NO_OPPORTUNITY: 0, NOT_OBSERVED: 7 },
	},
	play: async ({ canvas }) => {
		const legend = canvas.getByRole("list", { name: LEGEND });
		await expect(within(legend).getAllByRole("listitem")).toHaveLength(2);
		await expect(within(legend).queryByText("Needs attention")).toBeNull();
	},
});

export const DirectReviewAndStandingFilter = meta.story({
	args: { directLatest: true, standingFilter: { onSelect: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: /^Latest review/u })).toHaveAttribute(
			"href",
			expect.stringContaining("review:5d1e2a3b-0000-4000-8000-000000000909"),
		);
		await userEvent.click(canvas.getByRole("button", { name: /Mixed/u }));
		await expect(args.standingFilter?.onSelect).toHaveBeenCalledWith("MIXED");
	},
});

export const NothingReviewedYet = meta.story({
	args: {
		latestReview: undefined,
		counts: { STRENGTH: 0, MIXED: 0, DEVELOPING: 0, NO_OPPORTUNITY: 0, NOT_OBSERVED: 16 },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No review recorded yet")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /review/iu })).toBeNull();
		await expect(
			within(canvas.getByRole("list", { name: LEGEND }))
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toEqual(["16No standing yet"]);
		await expect(canvas.getByRole("link", { name: "See all practice groups" })).toBeVisible();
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
		const cut = canvas.getByText(/^after Queue retry policy/u);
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
		await expect(canvas.getByText("on #905")).toBeVisible();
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

/** A workspace with no practices: the chip shows no recorded review, and the card has nothing to count. */
export const Empty = meta.story({
	args: {
		latestReview: undefined,
		counts: { STRENGTH: 0, MIXED: 0, DEVELOPING: 0, NO_OPPORTUNITY: 0, NOT_OBSERVED: 0 },
		practiceCount: 0,
		groupCount: 0,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No review recorded yet")).toBeVisible();
		await expect(canvas.getByText("No practices set up yet")).toBeVisible();
		await expect(canvas.queryByRole("list", { name: LEGEND })).toBeNull();
		await expect(canvas.getByRole("link", { name: "See all practice groups" })).toBeVisible();
	},
});

/**
 * The title, the introduction with who can see the page, and the destination stand while the counts
 * load; only the chip and the counts wait, and no count is shown as zero in the meantime.
 */
export const Loading = meta.story({
	args: { loading: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Practices");
		await expect(canvas.getByRole("button", { name: "Who can see this page" })).toBeVisible();
		await expect(canvas.queryByText("16 practices in 5 groups")).toBeNull();
		await expect(canvas.queryByRole("list", { name: LEGEND })).toBeNull();
		await expect(canvas.getByRole("link", { name: "See all practice groups" })).toBeVisible();
	},
});

/**
 * Who can see the page stays beside the intro, a place that does not go away. No admin opens the
 * page, and the results admins see on the work name nobody.
 */
export const SaysWhoCanSeeIt = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Who can see this page" }));
		const popup = within(await settledPopup());
		await expect(popup.getByText(PROFILE_AUDIENCE)).toBeVisible();
		await expect(popup.queryByText(/read-only view|per-person/iu)).toBeNull();
	},
});

/** The ring says what it counts beside it, and reaches the (i) over the link that covers the box. */
export const ExplainsTheRing = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "About your standing" }));
		const panel = within(await settledPopup());
		await expect(panel.getByText(/It is not a grade\./u)).toBeVisible();
		await expect(panel.getByText(/Gray means no standing yet/u)).toBeVisible();
		await expect(
			panel.getByText(/A practice group brings related practices together/u),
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

/**
 * The five standings at 320 px: the legend wraps and the destination takes the row under it,
 * without widening the page.
 */
export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const title = canvas.getByText("Latest review");
		const work = canvas.getByText(/after #releases/u);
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
