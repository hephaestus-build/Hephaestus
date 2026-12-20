import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { AskTeamQuestionForm, QUESTION_MAX_LENGTH } from "./AskTeamQuestionForm";

const meta = preview.meta({
	component: AskTeamQuestionForm,
	tags: ["autodocs"],
	args: { text: "", onTextChange: fn(), onAsk: fn() },
});

/** Who reads the question, and that it goes to the workspace's AI model, shows before anything is typed. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const field = canvas.getByRole("textbox", { name: "Your question" });
		await expect(field).toHaveAccessibleDescription(/also members who join later/u);
		await expect(canvas.getByText(/even if you turned off AI in your settings/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Ask" })).toBeEnabled();
	},
});

/** Ask sends the question without the spaces around it. */
export const Asked = meta.story({
	args: { text: "  Which part should we test first?  " },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Ask" }));
		await expect(args.onAsk).toHaveBeenCalledWith("Which part should we test first?");
	},
});

/** An empty question is not sent, and the field says why. */
export const Missing = meta.story({
	args: { text: "   " },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Ask" }));
		await expect(canvas.getByText("Write your question.")).toBeVisible();
		await expect(args.onAsk).not.toHaveBeenCalled();
	},
});

/** The limit counts characters as the server does: the emoji at the end is one, so this question is just too long. */
export const TooLong = meta.story({
	args: { text: `${"a".repeat(QUESTION_MAX_LENGTH)}😀` },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Ask" }));
		await expect(
			canvas.getByText("4,001 of 4,000 characters. Shorten your question."),
		).toBeVisible();
		await expect(args.onAsk).not.toHaveBeenCalled();
	},
});

/** At the limit with an emoji, which is two UTF-16 units but one character for the server. */
export const AtTheLimit = meta.story({
	args: { text: `${"a".repeat(QUESTION_MAX_LENGTH - 1)}😀` },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Ask" }));
		await expect(args.onAsk).toHaveBeenCalledOnce();
	},
});

/** The question stays as sent while the Ask runs. */
export const Pending = meta.story({
	args: { text: "Which part should we test first?", pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Asking…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("textbox", { name: "Your question" })).toHaveAttribute(
			"readonly",
		);
	},
});

/** The server's own sentence, which says what the member waits for. */
export const TooMany = meta.story({
	args: {
		text: "And the second lane?",
		error: {
			kind: "TOO_MANY",
			detail:
				"Hephaestus has not answered your earlier questions yet. Ask again when it has answered one.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/has not answered your earlier questions yet/u,
		);
		await expect(canvas.getByRole("textbox", { name: "Your question" })).toHaveValue(
			"And the second lane?",
		);
	},
});

/** The server refused the text itself: it has no character that a reader sees. The text stays. */
export const Invalid = meta.story({
	args: { text: "\u200B", error: { kind: "INVALID" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"Your question was not posted. Write it with letters or other characters that a reader can see.",
		);
	},
});

/** The server takes no question from this member here. The text stays, and no cause is named. */
export const Refused = meta.story({
	args: { text: "Is the caregiver lane done?", error: { kind: "REFUSED" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(/Your question was not posted\./u);
		await expect(canvas.getByRole("alert")).not.toHaveTextContent(/Try again/u);
	},
});

/** No answer arrived, so the form does not say whether the question is posted. The same Ask is safe to repeat. */
export const Failed = meta.story({
	args: { text: "Why did the lane fail?", error: { kind: "FAILED" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not confirm that your question was posted. Try again.",
		);
	},
});
