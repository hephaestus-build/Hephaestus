import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ConsentPrompt } from "~/components/options/ConsentPrompt";

const meta = preview.meta({
	component: ConsentPrompt,
	tags: ["autodocs"],
	args: {
		instanceHost: "hephaestus.build",
		webAppOrigin: "https://hephaestus.build",
		checking: false,
		onCheckAgain: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("link", { name: /Open Hephaestus/u })).toHaveAttribute(
			"href",
			"https://hephaestus.build",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Check again" }));
		await expect(args.onCheckAgain).toHaveBeenCalledOnce();
	},
});

export const Checking = meta.story({
	args: { checking: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Checking…" })).toBeDisabled();
	},
});
