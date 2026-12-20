import preview from "#.storybook/preview";

import { STORY_CONTRIBUTORS, STORY_PROJECT_LEAD } from "@/stories/people-story-data";

import { AboutTeamSection } from "./AboutTeamSection";

const meta = preview.meta({
	component: AboutTeamSection,
	parameters: {
		layout: "centered",
	},
	tags: ["autodocs"],
});

export const Default = meta.story({
	args: {
		projectManager: STORY_PROJECT_LEAD,
		contributors: STORY_CONTRIBUTORS.slice(0, 2),
		isContributorsLoading: false,
		isContributorsError: false,
	},
});

export const IsLoading = meta.story({
	args: {
		...Default.input.args,
		contributors: [],
		isContributorsLoading: true,
	},
});

export const IsError = meta.story({
	args: {
		...Default.input.args,
		contributors: [],
		isContributorsError: true,
	},
});

export const NoContributors = meta.story({
	args: {
		...Default.input.args,
		contributors: [],
	},
});
