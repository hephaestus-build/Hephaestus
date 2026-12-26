import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { AboutHeroSection } from "./AboutHeroSection";

const meta = preview.meta({
	component: AboutHeroSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("heading", { name: "About Hephaestus" })).toBeVisible();
		const still = canvasElement.querySelector("img");
		await waitFor(async () => expect(still?.naturalWidth).toBeGreaterThan(0));
		if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
			await expect(still).toBeVisible();
			await expect(canvas.queryByRole("button")).toBeNull();
		}
	},
});

export const Dark = meta.story({ ...Default.input, globals: { theme: "dark" } });
export const Narrow = meta.story({ ...Default.input, globals: { viewport: { value: "reflow" } } });

/** When the browser can animate the flame, the same control pauses and resumes it. */
export const PauseAndResume = meta.story({
	play: async ({ canvas, userEvent }) => {
		if (
			window.matchMedia("(prefers-reduced-motion: reduce)").matches ||
			!document.createElement("canvas").getContext("webgl2")
		) {
			await expect(canvas.queryByRole("button")).toBeNull();
			return;
		}
		const pause = await canvas.findByRole(
			"button",
			{ name: "Pause flame animation" },
			{ timeout: 5000 },
		);
		await userEvent.click(pause);
		await expect(canvas.getByRole("button", { name: "Resume flame animation" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getByRole("button", { name: "Pause flame animation" })).toHaveFocus();
	},
});
