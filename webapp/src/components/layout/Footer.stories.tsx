import type { Meta, StoryObj } from "@storybook/react";
import { expect } from "storybook/test";

import { hoursBefore } from "@/stories/story-clock";

import Footer from "./Footer";

const meta = {
	component: Footer,
	parameters: {
		layout: "fullscreen",
	},
	globals: { viewport: { value: "desktop" } },
	tags: ["autodocs"],
} satisfies Meta<typeof Footer>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {
	args: {
		buildInfo: undefined,
	},
};

/** While this server publishes Hephaestus in numbers, the footer links it. */
export const WithHephaestusInNumbers: Story = {
	args: { buildInfo: undefined, showPublicUsage: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Hephaestus in numbers" })).toHaveAttribute(
			"href",
			"/usage",
		);
	},
};

export const Preview: Story = {
	args: {
		buildInfo: {
			branch: "feat/new-footer-design",
			commit: "a1b2c3d4e5f6g7h8i9j0",
			deployedAt: hoursBefore(3).toISOString(),
		},
	},
};

export const PreviewNoTime: Story = {
	args: {
		buildInfo: {
			branch: "fix/mobile-layout",
			commit: "9876543",
		},
	},
};

export const Mobile: Story = {
	args: {
		buildInfo: {
			branch: "fix/mobile-layout",
			commit: "9876543",
			deployedAt: hoursBefore(10).toISOString(),
		},
	},
	globals: {
		viewport: {
			value: "mobile1",
			isRotated: false,
		},
	},
};
