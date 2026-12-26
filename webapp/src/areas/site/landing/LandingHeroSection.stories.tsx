import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingHeroSection, LandingConversation } from "./LandingHeroSection";

const meta = preview.meta({
	component: LandingHeroSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const heading = canvas.getByRole("heading", { level: 1, name: "Your personal AI mentor." });
		await expect(heading).toBeVisible();
		await expect(canvas.getByText("Hephaestus gets to know you and helps you grow.")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^What can I ask/u })).toHaveAttribute(
			"href",
			expect.stringContaining("user/ask-hephaestus#try-something-out"),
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
			className="mx-auto w-144 bg-background p-8 text-foreground"
		>
			<LandingConversation />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Example conversation")).toBeVisible();
		await expect(canvas.getByText(/I say yes too quickly/u)).toBeVisible();
		await expect(canvas.getByText("How would you ask your teammate?")).toBeVisible();
	},
});
