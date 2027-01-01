import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { PublicHeader } from "./PublicHeader";

const meta = preview.meta({
	component: PublicHeader,
	args: { session: "signed-out", sessionRetryPending: false, onSignIn: fn(), onRetrySession: fn() },
	parameters: { layout: "fullscreen" },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Sign in with a passkey" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Sign in" })).toBeEnabled();
	},
});
export const Landing = meta.story({ args: { passkey: { pending: false, onSignIn: fn() } } });
export const Loading = meta.story({ args: { session: "loading" } });
export const Unchecked = meta.story({ args: { session: "unchecked" } });
export const Unavailable = meta.story({ args: { session: "unavailable" } });
export const Reconnecting = meta.story({
	args: { session: "unavailable", sessionRetryPending: true },
});
