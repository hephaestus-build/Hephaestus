import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { BrowserAssistantSection } from "./BrowserAssistantSection";

const meta = preview.meta({
	component: BrowserAssistantSection,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { granted: false, onGrantedChange: fn() },
});

const SWITCH = "Let this browser’s assistant use Hephaestus pages";

/** Off by default. One press turns the grant on for this browser. */
export const Off = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: SWITCH });
		await expect(control).not.toBeChecked();
		await userEvent.click(control);
		await expect(args.onGrantedChange).toHaveBeenCalledWith(true);
	},
});

/** On. One press ends the grant, and the route unregisters the tools at once. */
export const On = meta.story({
	args: { granted: true },
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: SWITCH });
		await expect(control).toBeChecked();
		await userEvent.click(control);
		await expect(args.onGrantedChange).toHaveBeenCalledWith(false);
	},
});

/** An assistant never changes its own grant: the switch is hidden from the page tools. */
export const HiddenFromPageTools = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: SWITCH })).toHaveAttribute("data-agent-hidden");
	},
});

export const Dark = meta.story({ args: { granted: true }, globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
