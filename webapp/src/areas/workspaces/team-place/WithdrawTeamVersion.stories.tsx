import { expect, fn, screen, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { WithdrawTeamVersion } from "./WithdrawTeamVersion";

const meta = preview.meta({
	component: WithdrawTeamVersion,
	tags: ["autodocs"],
	args: { versionNumber: 2, onWithdraw: fn(), headingId: "project-review-heading" },
});

export const Default = meta.story({
	play: async ({ canvas, args }) => {
		await expect(canvas.getByRole("button", { name: "Withdraw this version" })).toBeEnabled();
		await expect(args.onWithdraw).not.toHaveBeenCalled();
	},
});

/** The confirmation says what is deleted now, what a cleanup deletes later, and what stays. */
export const Confirming = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Withdraw this version" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Withdraw version 2?" });
		await expect(dialog).toHaveTextContent(/You cannot undo this\./u);
		await expect(dialog).toHaveTextContent(/Deleted now.*“Evidence no longer available”/u);
		await expect(dialog).toHaveTextContent(/Deleted later.*observations, problems and feedback/u);
		await expect(dialog).toHaveTextContent(/Stays.*decisions with their notes/u);
		await expect(args.onWithdraw).not.toHaveBeenCalled();
	},
});

export const Confirmed = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Withdraw this version" }));
		await userEvent.click(await screen.findByRole("button", { name: "Withdraw version" }));
		await expect(args.onWithdraw).toHaveBeenCalledOnce();
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
	},
});

/** Cancel withdraws nothing, and focus goes back to the button. */
export const Cancelled = meta.story({
	play: async ({ canvas, args }) => {
		const button = canvas.getByRole("button", { name: "Withdraw this version" });
		await userEvent.click(button);
		await userEvent.click(await screen.findByRole("button", { name: "Cancel" }));
		await waitFor(async () => expect(button).toHaveFocus());
		await expect(args.onWithdraw).not.toHaveBeenCalled();
	},
});

export const Pending = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Withdrawing…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Another change was in progress, so the same request can succeed now. */
export const Busy = meta.story({
	args: { error: "BUSY" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(/was not withdrawn\. Try again\./u);
	},
});

/** The server does not let this member withdraw, so the page does not ask them to try again. */
export const Refused = meta.story({
	args: { error: "REFUSED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("You cannot withdraw this version.");
		await expect(canvas.getByRole("alert")).not.toHaveTextContent(/Try again/u);
	},
});

/** The answer was an error or was lost, so the page does not say whether the version is withdrawn. */
export const Failed = meta.story({
	args: { error: "FAILED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not confirm the withdrawal. Try again.",
		);
	},
});

/** In a list, each button and each confirmation names its own version. */
export const InAList = meta.story({
	args: { versionTitle: "Journey map, version 2" },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Withdraw Journey map, version 2" }));
		await expect(
			await screen.findByRole("alertdialog", { name: "Withdraw Journey map, version 2?" }),
		).toBeVisible();
	},
});
