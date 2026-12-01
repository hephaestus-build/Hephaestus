import type { Meta, StoryObj } from "@storybook/react";

import { withStandardPage } from "@/stories/decorators";
import { STORY_CONTRIBUTORS, STORY_PROJECT_LEAD } from "@/stories/people-story-data";

import { AboutPage } from "./AboutPage";

const meta = {
	component: AboutPage,
	tags: ["autodocs"],
	parameters: {
		layout: "fullscreen",
	},
	decorators: [withStandardPage],
} satisfies Meta<typeof AboutPage>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Showcase: Story = {
	args: {
		isPending: false,
		isError: false,
		otherContributors: STORY_CONTRIBUTORS,
		projectManager: STORY_PROJECT_LEAD,
	},
};

export const IsLoading: Story = {
	args: {
		isPending: true,
		isError: false,
		otherContributors: [],
		projectManager: STORY_PROJECT_LEAD,
	},
};

export const IsError: Story = {
	args: {
		isPending: false,
		isError: true,
		otherContributors: [],
		projectManager: STORY_PROJECT_LEAD,
	},
};

export const NoContributors: Story = {
	args: {
		isPending: false,
		isError: false,
		otherContributors: [],
		projectManager: STORY_PROJECT_LEAD,
	},
};
