import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { focusedChanges } from "@/stories/practice-detail-story-mock-data";

import { PracticeStandingChips } from "./PracticeStandingChips";

/**
 * Where the reader stands on a practice, under the practice level's title: the standing and its
 * trend, and the basis where it includes earlier reviews. It draws only once the standing is read,
 * so it has no loading or error state of its own; the level shows those.
 */
const meta = preview.meta({
	component: PracticeStandingChips,
	parameters: { layout: "padded" },
	args: { practice: focusedChanges },
});

/** The trend says in its sentence what it compares; no "Trend:" before it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const trend = canvas.getByRole("button", {
			description:
				/Compares your last .+ reviewed pieces? of work with the .+ before (?:it|them)\.$/u,
		});
		await expect(trend.textContent).not.toMatch(/Trend:/u);
		await expect(canvas.queryByText("Standing:")).toBeNull();
	},
});

/** Every observation that counts says that the practice did not apply: no standing yet, and why. */
export const NeverApplied = meta.story({
	args: { practice: { ...focusedChanges, standing: "NO_OPPORTUNITY", doesNotApplyOnly: true } },
	play: async ({ canvas }) => {
		const badge = canvas.getByRole("button", { name: "No standing yet" });
		await expect(badge).toHaveAccessibleDescription(/did not apply to your work/u);
	},
});

/** The standing includes earlier observations whose criterion version is unavailable. */
export const EarlierReviewsCriteriaUnknown = meta.story({
	args: {
		practice: {
			...focusedChanges,
			standing: "MIXED",
			basis: "EARLIER_REVIEWS_CRITERIA_UNKNOWN",
			direction: null,
			trendSupport: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Based on earlier reviews, the criteria might have changed"),
		).toBeVisible();
	},
});

/**
 * No review has looked at this practice yet. The badge reads "No standing yet" and explains why, and
 * the trend has nothing to compare.
 */
export const NotReviewedYet = meta.story({
	args: {
		practice: { ...focusedChanges, standing: "NOT_OBSERVED", direction: null, trendSupport: null },
	},
	play: async ({ canvas }) => {
		const badge = canvas.getByRole("button", { name: "No standing yet" });
		await expect(badge).toHaveAccessibleDescription(
			"This practice has no standing from your work in the last 90 days.",
		);
		await expect(canvas.getByText("Not enough to compare")).toBeVisible();
		await expect(canvas.queryByText(/^Based on earlier reviews/u)).toBeNull();
	},
});

export const CompactWithoutTrend = meta.story({
	args: {
		compact: true,
		practice: { ...focusedChanges, standing: "MIXED", direction: null, trendSupport: null },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Mixed feedback" })).toBeVisible();
		await expect(canvas.queryByText("Not enough to compare")).toBeNull();
	},
});

/**
 * The observations that count did not settle the question, and not all of them say that the
 * practice did not apply: the badge gives the standing's own sentence, not "This is not a gap".
 */
export const NothingSettled = meta.story({
	args: {
		practice: {
			...focusedChanges,
			standing: "NO_OPPORTUNITY",
			doesNotApplyOnly: false,
			direction: null,
			trendSupport: null,
		},
	},
	play: async ({ canvas }) => {
		const badge = canvas.getByRole("button", { name: "No standing yet" });
		await expect(badge).toHaveAccessibleDescription(/the evidence did not settle the question\.$/u);
		await expect(badge).not.toHaveAccessibleDescription(/This is not a gap/u);
	},
});
