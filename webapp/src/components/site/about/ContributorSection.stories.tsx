import { expect } from "storybook/test";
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
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not load the contributor list",
		);
	},
});

export const NoContributors = meta.story({
	args: { contributors: [], loading: false, isError: false },
	play: async ({ canvasElement }) => {
		await expect(canvasElement).toHaveTextContent(
			"Contributors — students, researchers and open-source contributors have built Hephaestus.",
		);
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
