import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, fn } from "storybook/test";

import { expectNoPageOverflow } from "@/stories/reflow";

import { BrowserAssistantSection } from "./BrowserAssistantSection";

const meta = {
	component: BrowserAssistantSection,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { granted: false, onGrantedChange: fn() },
} satisfies Meta<typeof BrowserAssistantSection>;

export default meta;
type Story = StoryObj<typeof meta>;

const SWITCH = "Let this browser’s assistant use Hephaestus pages";

/** Off by default. One press turns the grant on for this browser. */
export const Off: Story = {
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: SWITCH });
		await expect(control).not.toBeChecked();
		await userEvent.click(control);
		await expect(args.onGrantedChange).toHaveBeenCalledWith(true);
	},
};

/** On. One press ends the grant, and the route unregisters the tools at once. */
export const On: Story = {
	args: { granted: true },
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: SWITCH });
		await expect(control).toBeChecked();
		await userEvent.click(control);
		await expect(args.onGrantedChange).toHaveBeenCalledWith(false);
	},
};

/** An assistant never changes its own grant: the switch is hidden from the page tools. */
export const HiddenFromPageTools: Story = {
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: SWITCH })).toHaveAttribute("data-agent-hidden");
	},
};

export const Dark: Story = { args: { granted: true }, globals: { theme: "dark" } };

export const Reflow: Story = {
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
};
