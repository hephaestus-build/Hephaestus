import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingClosingSection } from "./LandingClosingSection";

const meta = preview.meta({
	component: LandingClosingSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
	args: { onSignIn: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Sign in" }));
		await expect(args.onSignIn).toHaveBeenCalledOnce();
	},
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
