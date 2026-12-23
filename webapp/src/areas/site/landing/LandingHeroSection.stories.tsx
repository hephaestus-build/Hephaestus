import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingHeroSection } from "./LandingHeroSection";

const meta = preview.meta({
	component: LandingHeroSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
	args: { onSignIn: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const heading = canvas.getByRole("heading", { level: 1, name: "Your personal AI mentor." });
		await expect(heading).toBeVisible();
		await expect(canvas.getByRole("link", { name: "See an example of feedback" })).toHaveAttribute(
			"href",
			"/example",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Sign in" }));
		await expect(args.onSignIn).toHaveBeenCalledOnce();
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
	render: (args) => (
		<div data-readme-export="landing-hero" className="mx-auto w-360 bg-background">
			<LandingHeroSection {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hi, I’m Hephaestus.")).toBeVisible();
		await expect(canvas.getByText("Next step:")).toBeVisible();
	},
});
