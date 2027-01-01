import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { PersonalUseControl } from "./PersonalUseControl";

/**
 * Under the AI choice in Settings: whether that choice also covers the questions the person asks
 * outside a workspace. Each state offers the one control that turns it the other way.
 */
const meta = preview.meta({
	component: PersonalUseControl,
	parameters: { layout: "centered" },
	args: { readiness: "CONFIRM_SCOPE", onConfirm: fn(), onWithdraw: fn() },
});

/** A choice made for workspace work only: the person can extend it to their own questions. */
export const NotConfirmed = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Use it outside a workspace too" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});

/** Confirmed and ready: the reverse is to withdraw it. */
export const Confirmed = meta.story({
	args: { readiness: "READY" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText("Your AI choice also covers the questions you ask outside a workspace."),
		).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: "Stop using it outside a workspace" }),
		);
		await expect(args.onWithdraw).toHaveBeenCalledOnce();
	},
});

/** Confirmed, though no model is set up yet: still confirmed, so Withdraw shows. */
export const ConfirmedNotSetUp = meta.story({
	args: { readiness: "NOT_SET_UP" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Stop using it outside a workspace" }),
		).toBeVisible();
	},
});

export const PersonalLimit = meta.story({
	args: { readiness: "PERSONAL_LIMIT" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/youru monthly limit.*organization administrator/iu),
		).toBeVisible();
	},
});

export const OrganizationLimit = meta.story({
	args: { readiness: "ORGANIZATION_LIMIT" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/organization’s monthly limit.*organization administrator/iu),
		).toBeVisible();
	},
});

export const InstallationLimit = meta.story({
	args: { readiness: "INSTALLATION_LIMIT" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText(/installation’s monthly limit.*instance administrator/iu),
		).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: "Stop using it outside a workspace" }),
		);
		await expect(args.onWithdraw).toHaveBeenCalledOnce();
	},
});

/** While the change saves, the control waits: a second press sends nothing, and the focus stays. */
export const Saving = meta.story({
	args: { pending: true },
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("button", { name: "Use it outside a workspace too" });
		await expect(control).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(control);
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

/** No AI choice, or No AI: nothing to confirm. */
export const NothingToConfirm = meta.story({
	args: { readiness: "AI_OFF" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
