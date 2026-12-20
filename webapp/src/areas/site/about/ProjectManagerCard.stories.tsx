import preview from "#.storybook/preview";

import { STORY_PROJECT_LEAD } from "@/stories/people-story-data";

import { ProjectManagerCard } from "./ProjectManagerCard";

const meta = preview.meta({
	component: ProjectManagerCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	argTypes: {
		projectManager: {
			description: "Project manager data object containing profile information",
		},
	},
});

export const Default = meta.story({
	args: {
		projectManager: STORY_PROJECT_LEAD,
	},
});

export const Placeholder = meta.story({
	args: {
		projectManager: {
			...STORY_PROJECT_LEAD,
			avatarUrl: "",
		},
	},
});
