import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { AdminProductFeedbackMoveReports } from "./AdminProductFeedbackMoveReports";

const meta = preview.meta({
	component: AdminProductFeedbackMoveReports,
	args: { count: 3, moving: false, onMove: fn() },
	tags: ["autodocs"],
});

export const Waiting = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Move to GitHub" }));
		await expect(args.onMove).not.toHaveBeenCalled();
		const confirm = within(await screen.findByRole("alertdialog"));
		await userEvent.click(confirm.getByRole("button", { name: "Move to GitHub" }));
		await expect(args.onMove).toHaveBeenCalledOnce();
	},
});

export const OneReport = meta.story({ args: { count: 1 } });

export const Moving = meta.story({
	args: { moving: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Moving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const NothingToMove = meta.story({
	args: { count: 0 },
	play: async ({ canvasElement }) => {
		await expect(canvasElement).toHaveTextContent("");
	},
});
