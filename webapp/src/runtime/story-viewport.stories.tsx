import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect } from "storybook/test";

/**
 * The width a story test plays at. Without a viewport of its own, a story gets the desktop width that
 * Chromatic snapshots. A story that names a viewport gets that one, and the next story starts at the
 * desktop width again, whatever ran before it.
 */
const meta = {
	render: () => <p>This page is as wide as the viewport of the story.</p>,
} satisfies Meta;

export default meta;
type Story = StoryObj<typeof meta>;

/** No viewport named: the desktop width, 1440 by 900. */
export const Desktop: Story = {
	play: async () => {
		await expect([window.innerWidth, window.innerHeight]).toEqual([1440, 900]);
	},
};

/** The reflow viewport, 320 by 568. */
export const Reflow: Story = {
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expect([window.innerWidth, window.innerHeight]).toEqual([320, 568]);
	},
};

/** After a narrow story, a story without a viewport plays at the desktop width again. */
export const DesktopAfterReflow: Story = {
	play: async () => {
		await expect([window.innerWidth, window.innerHeight]).toEqual([1440, 900]);
	},
};
