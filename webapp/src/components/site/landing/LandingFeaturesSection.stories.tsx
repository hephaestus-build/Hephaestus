import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { withMotionPreference } from "@/stories/motion-preference";

import { LandingFeaturesSection } from "./LandingFeaturesSection";
import styles from "./LandingVisuals.module.css";

const meta = preview.meta({
	component: LandingFeaturesSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story();

export const Mobile = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

function speechEntrance(lead: HTMLElement) {
	const figureClass = styles.speechFigure;
	const entrance =
		figureClass === undefined ? undefined : lead.closest(`.${figureClass}`)?.parentElement;
	if (entrance == null) {
		throw new Error("The speech figure must be present");
	}
	return entrance;
}

export const SpeechAppearsOnScroll = meta.story({
	beforeEach: withMotionPreference(false),
	decorators: [
		(Story) => (
			<>
				<div aria-hidden className="h-dvh" />
				<Story />
			</>
		),
	],
	play: async ({ canvas }) => {
		const lead = canvas.getByText("Not sure which one to fix first?");
		const entrance = speechEntrance(lead);
		await expect(entrance.style.opacity).toBe("0");
		entrance.scrollIntoView({ block: "center", behavior: "instant" });
		await waitFor(async () => {
			await expect(entrance).toHaveStyle({ opacity: "1", transform: "none" });
		});
	},
});

export const SpeechAtRestUnderReducedMotion = meta.story({
	...SpeechAppearsOnScroll.input,
	beforeEach: withMotionPreference(true),
	play: async ({ canvas }) => {
		const entrance = speechEntrance(canvas.getByText("Not sure which one to fix first?"));
		await expect(entrance).toHaveStyle({ opacity: "1", transform: "none" });
	},
});
