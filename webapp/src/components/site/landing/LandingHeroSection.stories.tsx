import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { withAnimationTime } from "@/stories/animation-time";
import { withMotionPreference } from "@/stories/motion-preference";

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

let headingStartedHidden = false;

function observeHeadline(reduceMotion: boolean) {
	return () => {
		const restoreMedia = withMotionPreference(reduceMotion)();
		headingStartedHidden = false;
		// Record the initial style before the entrance can finish, including on a settled preview.
		const observer = new MutationObserver((records) => {
			headingStartedHidden ||= records.some(
				({ target, oldValue }) =>
					target instanceof HTMLHeadingElement &&
					target.id === "landing-hero-heading" &&
					/\bopacity:\s*0(?:;|$)/u.test(oldValue ?? ""),
			);
		});
		observer.observe(document.body, {
			subtree: true,
			attributeFilter: ["style"],
			attributeOldValue: true,
		});
		return () => {
			observer.disconnect();
			restoreMedia();
		};
	};
}

export const HeadlineEnters = meta.story({
	beforeEach: observeHeadline(false),
	decorators: [withAnimationTime()],
	play: async ({ canvas }) => {
		const heading = canvas.getByRole("heading", { name: /Get better at the work you already do/u });
		await waitFor(async () => {
			await expect(headingStartedHidden).toBe(true);
			await expect(heading).toHaveStyle({ opacity: "1", transform: "none" });
		});
	},
});

export const HeadlineAtRestUnderReducedMotion = meta.story({
	beforeEach: observeHeadline(true),
	decorators: [withAnimationTime()],
	play: async ({ canvas }) => {
		const heading = canvas.getByRole("heading", { name: /Get better at the work you already do/u });
		await expect(headingStartedHidden).toBe(false);
		await expect(heading).toHaveStyle({ opacity: "1", transform: "none" });
	},
});
