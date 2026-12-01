import type { Meta, StoryObj } from "@storybook/react";
import { expect } from "storybook/test";

import { STORY_CONTRIBUTOR, STORY_LONG_NAME_CONTRIBUTOR } from "@/stories/people-story-data";

import { ContributorCard } from "./ContributorCard";

/**
 * ContributorCard component for displaying individual contributor information
 * with avatar, name, and GitHub profile link.
 */
const meta = {
	component: ContributorCard,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	argTypes: {
		size: {
			control: "select",
			options: ["sm", "md"],
			description: "Size of the contributor card",
		},
		className: {
			control: "text",
			description: "Additional CSS classes",
		},
	},
} satisfies Meta<typeof ContributorCard>;

export default meta;
type Story = StoryObj<typeof meta>;

/**
 * Default contributor card with medium size.
 */
export const Default: Story = {
	args: {
		contributor: STORY_CONTRIBUTOR,
	},
	play: async ({ canvas }) => {
		// The fixture avatar is inline, so the image shows with no network and no fallback initials.
		await expect(await canvas.findByRole("img", { name: "ada-lindqvist’s avatar" })).toBeVisible();
		await expect(canvas.queryByText("AL")).not.toBeInTheDocument();
	},
};

/**
 * Small contributor card for compact layouts.
 */
export const Small: Story = {
	args: {
		contributor: STORY_CONTRIBUTOR,
		size: "sm",
	},
};

/**
 * Card with longer name and username to test text wrapping.
 */
export const LongName: Story = {
	args: {
		contributor: STORY_LONG_NAME_CONTRIBUTOR,
		size: "md",
	},
};

/**
 * Small card with long name to test compact layout handling.
 */
export const LongNameSmall: Story = {
	args: {
		contributor: STORY_LONG_NAME_CONTRIBUTOR,
		size: "sm",
	},
};
