import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { STORY_CONTRIBUTORS, STORY_PROJECT_LEAD } from "@/stories/people-story-data";

import { AboutPage } from "./AboutPage";
import { PROJECT_LEAD } from "./project-lead";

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
		loading: false,
		isError: false,
		otherContributors: STORY_CONTRIBUTORS,
		projectManager: STORY_PROJECT_LEAD,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("An AI mentor for the work you are doing.")).toBeVisible();
		await expect(canvas.getByText(/No study results are published yet/u)).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "People" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^How research use works/u })).toBeVisible();
	},
});

export const IsLoading = meta.story({
	args: {
		loading: true,
		isError: false,
		otherContributors: [],
		projectManager: STORY_PROJECT_LEAD,
	},
});

export const IsError = meta.story({
	args: {
		loading: false,
		isError: true,
		otherContributors: [],
		projectManager: STORY_PROJECT_LEAD,
	},
});

export const NoContributors = meta.story({
	args: {
		loading: false,
		isError: false,
		otherContributors: [],
		projectManager: { ...PROJECT_LEAD, avatarUrl: "" },
	},
});

export const Mobile = meta.story({
	args: NoContributors.input.args,
	parameters: { chromatic: { viewports: [390] } },
	globals: { viewport: { value: "phone390" } },
});

export const DarkMode = meta.story({
	args: NoContributors.input.args,
	globals: { theme: "dark" },
});
