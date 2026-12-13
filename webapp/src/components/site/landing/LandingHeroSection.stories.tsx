import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingHeroSection } from "./LandingHeroSection";

const meta = preview.meta({
	component: LandingHeroSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const heading = canvas.getByRole("heading", { level: 1, name: "Your personal AI mentor." });
		await expect(heading).toBeVisible();
		await expect(canvas.getByRole("link", { name: "See a worked example" })).toHaveAttribute(
			"href",
			"/example",
		);
		const work = canvas.getByRole("region", { name: "Your personal AI mentor." });
		await expect(work.getAnimations({ subtree: true })).toHaveLength(0);
	},
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
