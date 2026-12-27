import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { precedes } from "@/test/dom";

import { ANSWER, STALE_ANSWER } from "./fixtures";
import { TeamMentorMessage } from "./TeamMentorMessage";

const meta = preview.meta({
	component: TeamMentorMessage,
	parameters: { layout: "padded" },
	args: {
		message: ANSWER,
		subject: "Team discussion message 3",
		anchorLink: () => <a href="#version-1" />,
	},
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
});

/** An answer cites places in the reviewed version, then lists What Hephaestus used. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus", { exact: true })).toBeVisible();
		await expect(canvas.getByText("AI", { exact: true })).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "Students × Define in version 1" }),
		).toHaveAttribute("href", "#version-1");
		const lastCitation = canvas.getByRole("link", { name: "Students × Ideate in version 1" });
		const used = canvas.getByRole("button", {
			name: "What Hephaestus used (Team discussion message 3)",
		});
		await expect(precedes(lastCitation, used)).toBe(true);
	},
});

/** Hephaestus did not write the review's feedback: one fixed line, with no cause. */
export const NotMentoringThisReview = meta.story({
	args: {
		message: {
			...ANSWER,
			status: "NOT_COMPOSED",
			body: undefined,
			citations: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus is not mentoring this review.")).toBeVisible();
		await expect(canvas.queryByText("AI", { exact: true })).toBeNull();
		await expect(canvas.queryByRole("button", { name: /What Hephaestus used/u })).toBeNull();
	},
});

/** A message that rests on a source that is gone arrives redacted, and shows one fixed line. */
export const Stale = meta.story({
	args: { message: STALE_ANSWER },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"This message is hidden because something it rests on is no longer available.",
			),
		).toBeVisible();
		await expect(canvas.queryByRole("group", { name: "Cited in the work" })).toBeNull();
		await expect(canvas.queryByText("AI", { exact: true })).toBeNull();
		await expect(canvas.queryByRole("button", { name: /What Hephaestus used/u })).toBeNull();
	},
});
