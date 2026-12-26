import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { LandingClosingSection } from "./LandingClosingSection";

const meta = preview.meta({
	component: LandingClosingSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
	args: { onSignIn: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Sign in" }));
		await expect(args.onSignIn).toHaveBeenCalledOnce();
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.scrollWidth).toBeLessThanOrEqual(320);
	},
});
