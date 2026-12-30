import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { PasskeySignInButton } from "./PasskeySignInButton";

const meta = preview.meta({
	component: PasskeySignInButton,
	args: { pending: false, onSignIn: fn() },
	parameters: { layout: "centered" },
});

export const Default = meta.story();

export const Header = meta.story({
	args: { inHeader: true },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Sign in with a passkey" }));
		await expect(args.onSignIn).toHaveBeenCalledOnce();
	},
});

export const Pending = meta.story({
	args: { inHeader: true, pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Signing in…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});
