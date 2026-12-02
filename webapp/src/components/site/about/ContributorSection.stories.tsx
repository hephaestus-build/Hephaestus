import preview from "#.storybook/preview";

import { STORY_CONTRIBUTOR, STORY_CONTRIBUTORS } from "@/stories/people-story-data";

import { ContributorSection } from "./ContributorSection";

const meta = preview.meta({
	component: ContributorSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	args: {
		contributors: STORY_CONTRIBUTORS.slice(0, 4),
		isLoading: false,
		isError: false,
	},
});

export const IsLoading = meta.story({
	args: {
		contributors: [],
		isLoading: true,
		isError: false,
	},
});

export const IsError = meta.story({
	args: {
		contributors: [],
		isLoading: false,
		isError: true,
	},
});

export const SingleContributor = meta.story({
	args: {
		contributors: [STORY_CONTRIBUTOR],
		isLoading: false,
		isError: false,
	},
});

export const ManyContributors = meta.story({
	args: {
		contributors: STORY_CONTRIBUTORS,
		isLoading: false,
		isError: false,
	},
});
