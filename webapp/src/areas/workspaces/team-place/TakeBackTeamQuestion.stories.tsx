import { expect, fn, screen, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { TakeBackTeamQuestion } from "./TakeBackTeamQuestion";

const meta = preview.meta({
	component: TakeBackTeamQuestion,
	tags: ["autodocs"],
	args: { onTakeBack: fn(), headingId: "project-review-discussion-heading" },
});

export const Default = meta.story({
	play: async ({ canvas, args }) => {
		await expect(canvas.getByRole("button", { name: "Take back" })).toBeEnabled();
		await expect(args.onTakeBack).not.toHaveBeenCalled();
	},
});

/** The confirmation says what leaves the discussion, and that it is for good. */
export const Confirming = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Take back" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Take back your question?" });
		await expect(dialog).toHaveTextContent(
			/Your question and your name leave the discussion for good/u,
		);
		await expect(dialog).toHaveTextContent(/answer to it loses its words/u);
		await expect(dialog).toHaveTextContent(/You cannot undo this\./u);
		await expect(args.onTakeBack).not.toHaveBeenCalled();
	},
});

export const Confirmed = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Take back" }));
		await userEvent.click(await screen.findByRole("button", { name: "Take back question" }));
		await expect(args.onTakeBack).toHaveBeenCalledOnce();
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
	},
});

/** Cancel takes nothing back, and focus goes back to the button. */
export const Cancelled = meta.story({
	play: async ({ canvas, args }) => {
		const button = canvas.getByRole("button", { name: "Take back" });
		await userEvent.click(button);
		await userEvent.click(await screen.findByRole("button", { name: "Cancel" }));
		await waitFor(async () => expect(button).toHaveFocus());
		await expect(args.onTakeBack).not.toHaveBeenCalled();
	},
});

export const Pending = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Taking back…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** No answer arrived, so the control makes no claim about the question. */
export const Failed = meta.story({
	args: { failed: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not confirm that your question was taken back. Try again.",
		);
	},
});
