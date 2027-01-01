import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { WhoCanHelp } from "./WhoCanHelp";

const meta = preview.meta({
	component: WhoCanHelp,
	args: {
		contact: "Our support channel: https://chat.example.org/support",
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /chat\.example\.org/u })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^user guide/u })).toBeVisible();
	},
});

/** The server names no contact. The imprint opens in a new tab, so an unsent report stays. */
export const NoContact = meta.story({
	args: { contact: undefined },
	play: async ({ canvas }) => {
		const imprint = canvas.getByRole("link", { name: /^imprint/u });
		await expect(imprint).toHaveAttribute("href", "/imprint");
		await expect(imprint).toHaveAttribute("target", "_blank");
	},
});

export const Loading = meta.story({ args: { contact: undefined, loading: true } });
