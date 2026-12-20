import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingHeroSection, LandingWorkIllustration } from "./LandingHeroSection";

const meta = preview.meta({
	component: LandingHeroSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const heading = canvas.getByRole("heading", { level: 1, name: "Your personal AI mentor." });
		await expect(heading).toBeVisible();
		await expect(canvas.getByRole("link", { name: "See an example of feedback" })).toHaveAttribute(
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

export const ReadmeExport = meta.story({
	render: () => (
		<div
			data-readme-export="landing-hero"
			className="mx-auto w-320 bg-background p-10 text-foreground"
		>
			<LandingWorkIllustration />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Illustration · example work and feedback")).toBeVisible();
		await expect(canvas.getByText("example/web-shop #34")).toBeVisible();
		await expect(canvas.getByText("Next step:")).toBeVisible();
	},
});
