import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { FeedbackResponseForm } from "@/components/practice-vocabulary/FeedbackResponseForm";
import { daysBefore } from "@/stories/story-clock";

import { Disagreement } from "./Disagreement";

const NOTE = "The description does link the issue, in the last line: “Closes #1402”.";

const meta = preview.meta({
	component: Disagreement,
	parameters: { layout: "padded" },
	args: { onDisagree: fn() },
});

export const NotYet = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "I disagree" }));
		await expect(args.onDisagree).toHaveBeenCalledOnce();
	},
});

export const Writing = meta.story({
	args: {
		children: (
			<FeedbackResponseForm
				name="Disagree with this Check"
				label="What is not right?"
				placeholder="Say what the Check missed or got wrong"
				submitLabel="Send"
				adminsCanRead={false}
				onSave={fn()}
				onCancel={fn()}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("form", { name: "Disagree with this Check" })).toBeVisible();
		await expect(
			canvas.getByText("Everyone who can read this work can read what you write here."),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "I disagree" })).not.toBeInTheDocument();
	},
});

export const Open = meta.story({
	args: { state: "OPEN", note: NOTE, time: <ReviewDayTime at={daysBefore(1)} /> },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Open")).toBeVisible();
		await expect(canvas.getByText(/Until then, the record counts as before/u)).toBeVisible();
		await expect(canvas.getByText("You wrote:")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "I disagree" })).not.toBeInTheDocument();
	},
});

/** "That was not my task": the person says that the Check names the wrong person. */
export const AboutThePerson = meta.story({
	args: {
		state: "OPEN",
		about: "PERSON",
		note: "I only rebased this pull request. The change is Ada’s.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You disagreed with who is named:")).toBeVisible();
	},
});

export const ByAnotherPerson = meta.story({
	args: { state: "OPEN", author: "Ada Lovelace", note: NOTE, onDisagree: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Ada Lovelace wrote:")).toBeVisible();
	},
});

export const Corrected = meta.story({
	args: {
		state: "CORRECTED",
		note: NOTE,
		decision: "The link was in the last line. The answer is now Met.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Corrected")).toBeVisible();
		await expect(canvas.getByText(/The answer is now Met/u)).toBeVisible();
	},
});

export const Withdrawn = meta.story({
	args: { state: "WITHDRAWN", note: NOTE },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Withdrawn")).toBeVisible();
	},
});

export const Stands = meta.story({
	args: {
		state: "STANDS",
		note: NOTE,
		decision:
			"“Closes #1402” is in a comment, not in the description. The practice asks for it there.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Stands")).toBeVisible();
	},
});

export const QuestionWasUnclear = meta.story({
	args: {
		state: "CRITERION_UNCLEAR",
		note: NOTE,
		decision: "The practice does not say whether a comment counts as the description.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Question was unclear")).toBeVisible();
	},
});

export const LongNoteOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		state: "OPEN",
		note: `${NOTE} I added it after the first review and before the second one, so the second review should have seen it. The first review was right at its time.`,
		time: <ReviewDayTime at={daysBefore(1)} />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/The first review was right at its time/u)).toBeVisible();
	},
});
