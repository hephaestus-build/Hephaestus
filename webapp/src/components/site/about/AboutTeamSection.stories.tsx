import type { Meta, StoryObj } from "@storybook/react";

import { STORY_CONTRIBUTORS, STORY_PROJECT_LEAD } from "@/stories/people-story-data";

import { AboutTeamSection } from "./AboutTeamSection";

const meta = {
	component: AboutTeamSection,
	parameters: {
		layout: "centered",
	},
	tags: ["autodocs"],
} satisfies Meta<typeof AboutTeamSection>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {
	args: {
		projectManager: STORY_PROJECT_LEAD,
		contributors: STORY_CONTRIBUTORS.slice(0, 2),
		isContributorsLoading: false,
		isContributorsError: false,
	},
};

export const IsLoading: Story = {
	args: {
		...Default.args,
		isContributorsLoading: true,
	},
};

export const IsError: Story = {
	args: {
		...Default.args,
		isContributorsError: true,
	},
};

export const NoContributors: Story = {
	args: {
		...Default.args,
		contributors: [],
	},
};
