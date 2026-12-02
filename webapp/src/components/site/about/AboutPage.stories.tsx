import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { STORY_CONTRIBUTORS, STORY_PROJECT_LEAD } from "@/stories/people-story-data";

import { AboutPage } from "./AboutPage";

const meta = preview.meta({
	component: AboutPage,
	tags: ["autodocs"],
	parameters: {
		layout: "fullscreen",
	},
	decorators: [withStandardPage],
});

export const Showcase = meta.story({
	args: {
		isPending: false,
		isError: false,
		otherContributors: STORY_CONTRIBUTORS,
		projectManager: STORY_PROJECT_LEAD,
	},
});

export const IsLoading = meta.story({
	args: {
		isPending: true,
		isError: false,
		otherContributors: [],
		projectManager: STORY_PROJECT_LEAD,
	},
});

export const IsError = meta.story({
	args: {
		isPending: false,
		isError: true,
		otherContributors: [],
		projectManager: STORY_PROJECT_LEAD,
	},
});

export const NoContributors = meta.story({
	args: {
		isPending: false,
		isError: false,
		otherContributors: [],
		projectManager: STORY_PROJECT_LEAD,
	},
});
