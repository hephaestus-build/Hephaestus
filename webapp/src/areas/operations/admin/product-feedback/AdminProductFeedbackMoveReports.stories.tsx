import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { AdminProductFeedbackMoveReports } from "./AdminProductFeedbackMoveReports";

const meta = preview.meta({
	component: AdminProductFeedbackMoveReports,
	args: { count: 3, reportIds: ["a", "b", "c"], moving: false, onMove: fn() },
	tags: ["autodocs"],
});

export const Waiting = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Move to GitHub" }));
		await expect(args.onMove).not.toHaveBeenCalled();
		const confirm = within(await screen.findByRole("alertdialog"));
		await userEvent.click(confirm.getByRole("button", { name: "Move to GitHub" }));
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await expect(args.onMove).toHaveBeenCalledOnce();
		await expect(args.onMove).toHaveBeenCalledWith(args.reportIds);
	},
});

export const OneReport = meta.story({ args: { count: 1, reportIds: ["a"] } });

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
	args: { count: 0, reportIds: [] },
	play: async ({ canvasElement }) => {
		await expect(canvasElement).toHaveTextContent("");
	},
});
