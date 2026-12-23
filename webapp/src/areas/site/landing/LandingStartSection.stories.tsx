import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingStartSection } from "./LandingStartSection";

const meta = preview.meta({
	component: LandingStartSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
	args: { onSignIn: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Sign in" }));
		await expect(args.onSignIn).toHaveBeenCalledOnce();
		await expect(canvas.getByRole("link", { name: /^Set up Hephaestus/u })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^Use Hephaestus in a course/u })).toBeVisible();
	},
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
