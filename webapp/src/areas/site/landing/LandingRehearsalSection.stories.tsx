import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingRehearsalSection } from "./LandingRehearsalSection";

const meta = preview.meta({
	component: LandingRehearsalSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/Give them a moment/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Give feedback" }));
		await expect(canvas.getByText(/where you got stuck/u)).toBeVisible();
		await expect(canvas.queryByText(/Give them a moment/u)).toBeNull();
	},
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
