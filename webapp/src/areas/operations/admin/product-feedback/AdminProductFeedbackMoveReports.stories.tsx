import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { AdminProductFeedbackMoveReports } from "./AdminProductFeedbackMoveReports";

const meta = preview.meta({
	component: AdminProductFeedbackMoveReports,
	args: { reportIds: ["a", "b", "c"], moving: false, onMove: fn() },
	tags: ["autodocs"],
});

export const Waiting = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Move to GitHub" }));
		await expect(args.onMove).not.toHaveBeenCalled();
		const confirm = within(await screen.findByRole("alertdialog"));
		await userEvent.click(confirm.getByRole("button", { name: "Move to GitHub" }));
		await expect(args.onMove).toHaveBeenCalledOnce();
		await expect(args.onMove).toHaveBeenCalledWith(args.reportIds);
	},
});

export const OneReport = meta.story({ args: { reportIds: ["a"] } });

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
	args: { reportIds: [] },
	play: async ({ canvasElement }) => {
		await expect(canvasElement).toHaveTextContent("");
	},
});
