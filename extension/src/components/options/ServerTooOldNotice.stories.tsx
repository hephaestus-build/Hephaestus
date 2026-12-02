import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ServerTooOldNotice } from "./ServerTooOldNotice";

const meta = preview.meta({
	component: ServerTooOldNotice,
	args: {
		instanceHost: "hephaestus.example",
		serverVersion: "0.95.1",
		oldestServer: "1.0.0",
		checking: false,
		onCheckAgain: fn(),
	},
});

/** The server says which version it runs. */
export const KnownVersion = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByText(/runs version 0\.95\.1/u)).toBeVisible();
		await expect(canvas.getByText(/needs version 1\.0\.0 or newer/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Check again" }));
		await expect(args.onCheckAgain).toHaveBeenCalledOnce();
	},
});

/** A server from before 1.0 does not say, and the text does not guess. */
export const UnknownVersion = meta.story({
	args: { serverVersion: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/runs a version older than 1\.0\.0/u)).toBeVisible();
	},
});

/** A check is on its way; the control cannot send a second one. */
export const Checking = meta.story({
	args: { checking: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Checking…" })).toBeDisabled();
	},
});
