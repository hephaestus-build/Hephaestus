import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { HeroScene, LandingHeroSection } from "./LandingHeroSection";

const meta = preview.meta({
	component: LandingHeroSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
	args: {
		onSignIn: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		// One DOM serves the scattered and the stacked composition; a second copy means the
		// two layouts have drifted apart.
		await expect(canvas.getAllByText("Export reports to CSV")).toHaveLength(1);
	},
});

export const Mobile = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
});

export const Tablet = meta.story({
	parameters: {
		chromatic: { viewports: [768] },
	},
	globals: { viewport: { value: "tablet" } },
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

export const ReadmeExport = meta.story({
	parameters: {
		chromatic: { disableSnapshot: true },
	},
	render: (args) => (
		<div data-readme-export="landing-hero" className="mx-auto w-full max-w-[1280px] bg-background">
			<LandingHeroSection {...args} />
		</div>
	),
});

export const SceneExport = meta.story({
	parameters: {
		chromatic: { disableSnapshot: true },
	},
	render: () => (
		<div data-readme-export="feedback-scene" className="w-[56rem] bg-background p-6">
			<HeroScene />
		</div>
	),
});
