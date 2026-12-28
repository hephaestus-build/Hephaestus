import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { inStoryYear } from "@/stories/story-clock";

import { SavedFeedbackResponse } from "./SavedFeedbackResponse";

const response = {
	resolution: "ADDRESSED",
	comment: "The test now covers the empty list.",
	answeredAt: inStoryYear("01-20T12:00"),
	usefulness: "HELPFUL",
	ratingNote: "The example showed me which test was missing.",
	ratedAt: inStoryYear("01-21T12:00"),
} as const;

const meta = preview.meta({
	component: SavedFeedbackResponse,
	args: { response, onEditAnswer: fn(), onEditRating: fn(), onSave: fn(), onCancel: fn() },
});

export const AnswerAndRating = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Your answer", { exact: true })).toBeVisible();
		await expect(canvas.getByText(response.comment)).toBeVisible();
		await expect(canvas.getByText("Your rating", { exact: true })).toBeVisible();
		await expect(canvas.getByText(response.ratingNote)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Edit private answer note" }));
		await expect(args.onEditAnswer).toHaveBeenCalledWith(response.resolution);
		await userEvent.click(canvas.getByRole("button", { name: "Edit rating note" }));
		await expect(args.onEditRating).toHaveBeenCalledWith(response.usefulness);
	},
});

export const EditAnswerNote = meta.story({
	args: { answerDraft: "ADDRESSED", onEditAnswer: undefined, onEditRating: undefined },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("textbox", { name: "What did you change?" })).toHaveValue(
			response.comment,
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save answer note" }));
		await expect(args.onSave).toHaveBeenCalledWith(response.comment, false);
	},
});

export const EditNotApplicableNote = meta.story({
	args: {
		response: {},
		answerDraft: "NOT_APPLICABLE",
		onEditAnswer: undefined,
		onEditRating: undefined,
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByRole("textbox", { name: "Why does this not fit your work?" }),
		).not.toBeRequired();
		await userEvent.click(canvas.getByRole("button", { name: "Save answer" }));
		await expect(args.onSave).toHaveBeenCalledWith("", false);
	},
});

export const EditRatingNote = meta.story({
	args: { editRating: true, onEditAnswer: undefined, onEditRating: undefined },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("textbox", { name: "Rating note" })).toHaveValue(
			response.ratingNote,
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save rating note" }));
		await expect(args.onSave).toHaveBeenCalledWith(response.ratingNote, false);
	},
});

export const NoAnswerOrRating = meta.story({
	args: { response: {} },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("term")).toBeNull();
	},
});
