import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, fn, userEvent } from "storybook/test";

import { CommandPaletteButton } from "./CommandPaletteButton";

const meta = {
	component: CommandPaletteButton,
	args: { onOpen: fn(), onPrepare: fn() },
	tags: ["autodocs"],
	// The button lives in the header and shows its words by the header's width, not the window's.
	decorators: [
		(Story) => (
			<div className="@container/header">
				<Story />
			</div>
		),
	],
} satisfies Meta<typeof CommandPaletteButton>;
export default meta;
type Story = StoryObj<typeof meta>;

/** Pointing at the button loads the palette, so the press does not wait for it. */
export const Default: Story = {
	play: async ({ args, canvas }) => {
		const button = canvas.getByRole("button", { name: "Search pages and actions" });
		// The key that the reader's keyboard has: Meta on Apple platforms, Control elsewhere.
		await expect(button.getAttribute("aria-keyshortcuts")).toMatch(/^(?:Meta|Control)\+K$/u);
		await userEvent.hover(button);
		await expect(args.onPrepare).toHaveBeenCalled();
		await userEvent.click(button);
		await expect(args.onOpen).toHaveBeenCalledOnce();
	},
};

/** In a narrow header, under 768 CSS pixels, the button shows the icon only, under the same name. */
export const Compact: Story = {
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Search pages and actions" })).toBeVisible();
	},
};
