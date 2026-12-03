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
		loading: false,
		isError: false,
	},
});

export const IsLoading = meta.story({
	args: {
		contributors: [],
		loading: true,
		isError: false,
	},
});

export const IsError = meta.story({
	args: {
		contributors: [],
		loading: false,
		isError: true,
	},
});

export const SingleContributor = meta.story({
	args: {
		contributors: [STORY_CONTRIBUTOR],
		loading: false,
		isError: false,
	},
});

export const ManyContributors = meta.story({
	args: {
		contributors: STORY_CONTRIBUTORS,
		loading: false,
		isError: false,
	},
});
