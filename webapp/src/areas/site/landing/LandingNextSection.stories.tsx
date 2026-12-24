import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingNextSection } from "./LandingNextSection";

const meta = preview.meta({
	component: LandingNextSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		// The part is about what is not there yet, and says so before anything else.
		await expect(canvas.getByText("Where I’m headed")).toBeVisible();
		await expect(canvas.getByText("Want to try it on me first?")).toBeVisible();
	},
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
