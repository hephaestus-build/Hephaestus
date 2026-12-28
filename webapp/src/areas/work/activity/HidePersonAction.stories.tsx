import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";

import { HidePersonAction } from "./HidePersonAction";

const meta = preview.meta({
	component: HidePersonAction,
	parameters: { layout: "centered" },
	args: { name: "Ada Lovelace", pending: false, onConfirm: fn() },
});

/** The confirmation shows how to undo the change now or restore the person later. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Hide from activity" }));
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		const step = within(dialog);
		await expect(
			step.getByRole("heading", { name: "Hide Ada Lovelace from activity?" }),
		).toBeVisible();
		await expect(dialog).toHaveAccessibleDescription(
			/Select Undo right away or restore them later under Hidden people in Workspace settings\.$/u,
		);
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await userEvent.click(step.getByRole("button", { name: "Hide" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});

export const Cancelled = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Hide from activity" }));
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

export const Hiding = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Hiding…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
