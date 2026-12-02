import { fn } from "storybook/test";
import preview from "#.storybook/preview";

import { LandingPage } from "./LandingPage";

const meta = preview.meta({
	component: LandingPage,
	tags: ["autodocs"],
	parameters: {
		layout: "fullscreen",
	},
	args: {
		onSignIn: fn(),
	},
});

export const Default = meta.story();

export const Mobile = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
