import type { Meta, StoryObj } from "@storybook/react";

import { STORY_CONTRIBUTOR, STORY_CONTRIBUTORS } from "@/stories/people-story-data";

import { ContributorSection } from "./ContributorSection";

const meta = {
	component: ContributorSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
} satisfies Meta<typeof ContributorSection>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {
	args: {
		contributors: STORY_CONTRIBUTORS.slice(0, 4),
		isLoading: false,
		isError: false,
	},
};

export const IsLoading: Story = {
	args: {
		contributors: [],
		isLoading: true,
		isError: false,
	},
};

export const IsError: Story = {
	args: {
		contributors: [],
		isLoading: false,
		isError: true,
	},
};

export const SingleContributor: Story = {
	args: {
		contributors: [STORY_CONTRIBUTOR],
		isLoading: false,
		isError: false,
	},
};

export const ManyContributors: Story = {
	args: {
		contributors: STORY_CONTRIBUTORS,
		isLoading: false,
		isError: false,
	},
};
