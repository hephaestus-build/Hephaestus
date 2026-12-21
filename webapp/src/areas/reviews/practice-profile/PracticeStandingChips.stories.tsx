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
	tags: ["autodocs"],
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
