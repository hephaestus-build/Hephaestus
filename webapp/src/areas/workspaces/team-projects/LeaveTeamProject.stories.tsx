import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { LeaveTeamProject } from "./LeaveTeamProject";

const meta = preview.meta({
	component: LeaveTeamProject,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { teamName: "Wayfinding", onLeave: fn() },
});

/** Leaving asks first, and the confirmation says what the member loses, what stays and how to come back. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Leave team" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Leave Team Wayfinding?" });
		await expect(dialog).toHaveAccessibleDescription(
			/stays with the team, except the notes that you added/u,
		);
		await expect(args.onLeave).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Leave team" }));
		await expect(args.onLeave).toHaveBeenCalledOnce();
	},
});

export const Leaving = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Leaving…" })).toBeVisible();
	},
});

/** The server refused, so the member is still in the team and can try again. */
export const Refused = meta.story({
	args: { error: "Another change got in the way. Try again." },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Another change got in the way. Try again.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Leave team" })).toBeEnabled();
	},
});
