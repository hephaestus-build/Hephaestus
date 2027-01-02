import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import { FocusButton } from "./FocusButton";

const meta = preview.meta({
	component: FocusButton,
	args: { inFocus: false, pending: false, onToggle: fn() },
});

/** The outcome is not in focus yet. */
export const NotInFocus = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add to focus" }));
		await expect(args.onToggle).toHaveBeenCalledOnce();
	},
});

/** The same button takes it out again. */
export const InFocus = meta.story({
	args: { inFocus: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Remove from focus" })).toBeEnabled();
	},
});

/** The change is on its way, so a second press does nothing. */
export const Saving = meta.story({
	args: { pending: true },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Add to focus/u }));
		await expect(args.onToggle).not.toHaveBeenCalled();
	},
});
