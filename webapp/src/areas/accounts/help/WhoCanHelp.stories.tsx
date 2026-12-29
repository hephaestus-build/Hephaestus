import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WhoCanHelp } from "./WhoCanHelp";

const meta = preview.meta({
	component: WhoCanHelp,
	args: {
		contact: "Our support channel: https://chat.example.org/support",
		onLeave: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /chat\.example\.org/u })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^user guide/u })).toBeVisible();
	},
});

/** Neither the workspace nor the server names a contact. */
export const NoContact = meta.story({
	args: { contact: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "imprint" })).toHaveAttribute("href", "/imprint");
	},
});

export const Loading = meta.story({ args: { contact: undefined, loading: true } });
