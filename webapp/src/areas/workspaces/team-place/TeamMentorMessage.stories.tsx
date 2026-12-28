import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { precedes } from "@/test/dom";

import { ANSWER, CHOICE_POINT, STALE_ANSWER } from "./fixtures";
import { TeamChoicePoint } from "./TeamChoicePoint";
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

/** The feedback posted when the review sealed renders the same way. */
export const ReviewFeedback = meta.story({
	args: { message: { ...ANSWER, kind: "REVIEW_FEEDBACK" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Cited in the work" })).toBeVisible();
	},
});

/** Options and other parts that a caller adds sit between the citations and What Hephaestus used. */
export const WithOptions = meta.story({
	render: (args) => (
		<TeamMentorMessage {...args}>
			<p className="text-sm">An option from the caller</p>
		</TeamMentorMessage>
	),
	play: async ({ canvas }) => {
		const option = canvas.getByText("An option from the caller");
		const used = canvas.getByRole("button", { name: /^What Hephaestus used/u });
		await expect(precedes(option, used)).toBe(true);
	},
});

/** Hephaestus did not write the review's feedback: one fixed line, with no cause. */
export const NotMentoringThisReview = meta.story({
	args: {
		message: {
			...ANSWER,
			kind: "REVIEW_FEEDBACK",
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

/** Hephaestus did not answer a question: the refusal says only that it cannot answer here. */
export const CannotAnswerHere = meta.story({
	args: { message: { ...ANSWER, status: "NOT_COMPOSED", body: undefined, citations: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus cannot answer here.")).toBeVisible();
		await expect(canvas.queryByText("AI", { exact: true })).toBeNull();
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

/**
 * A message whose choice was about a problem that was then deleted. The server redacts it like any message whose
 * source is gone, so no options or way to record a decision show, even when a caller passes the choice.
 */
export const ChoiceProblemDeleted = meta.story({
	// Only review feedback can carry a choice.
	args: { message: { ...STALE_ANSWER, kind: "REVIEW_FEEDBACK" } },
	render: (args) => (
		<TeamMentorMessage {...args}>
			<TeamChoicePoint choicePoint={CHOICE_POINT} decision={fn()} />
		</TeamMentorMessage>
	),
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"This message is hidden because something it rests on is no longer available.",
			),
		).toBeVisible();
		await expect(canvas.queryByRole("region", { name: "A choice for the team" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Record a decision" })).toBeNull();
	},
});
