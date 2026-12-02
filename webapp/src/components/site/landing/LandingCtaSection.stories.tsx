import { fn } from "storybook/test";
import preview from "#.storybook/preview";
import { LandingCtaSection } from "./LandingCtaSection";

const meta = preview.meta({
	component: LandingCtaSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		onSignIn: fn(),
	},
});

export const Default = meta.story();

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
