import preview from "#.storybook/preview";

import { STORY_PROJECT_LEAD, storyAvatar } from "@/stories/people-story-data";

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
			id: 12_345,
			login: "techleader",
			name: "Alex Johnson",
			title: "Engineering manager",
			description:
				"Alex leads a software team and works on its architecture, planning, and developer experience.",
			avatarUrl: storyAvatar(102),
			htmlUrl: "https://github.com/techleader",
			websiteUrl: "https://example.com/alex-johnson",
		},
	},
});

export const LongDescription = meta.story({
	args: {
		projectManager: {
			id: 67_890,
			login: "innovator",
			name: "Dr. Sarah Chen",
			title: "Research director",
			description:
				"Sarah leads research projects in artificial intelligence, distributed systems, and human-computer interaction. She also works with engineering teams to test research ideas in software projects.",
			avatarUrl: storyAvatar(103),
			htmlUrl: "https://github.com/innovator",
			websiteUrl: "https://example.com/sarah-chen",
		},
	},
});
