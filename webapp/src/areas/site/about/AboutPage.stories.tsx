import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { withStandardPage } from "@/stories/decorators";
import { STORY_CONTRIBUTORS, STORY_PROJECT_LEAD } from "@/stories/people-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { AboutPage } from "./AboutPage";
import { PROJECT_LEAD } from "./project-lead";

const meta = preview.meta({
	component: AboutPage,
	tags: ["page"],
	parameters: {
		layout: "fullscreen",
		router: { initialUrl: "/about" },
	},
	decorators: [withStandardPage],
	args: {
		back: <PageBack parent={HOME_BACK_PARENT} />,
		server: {
			environmentName: "Production",
			build: {
				version: "0.74.0",
				commit: "cb544ad6fa0c1d2e3f405162738495a6b7c8d9e0",
			},
			showPublicUsage: true,
		},
	},
	argTypes: { back: { control: false } },
});

export const Showcase = meta.story({
	args: {
		projectManager: STORY_PROJECT_LEAD,
		contributors: { people: STORY_CONTRIBUTORS, state: { status: "ready" } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Back to Home" })).toBeVisible();
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("About Hephaestus");
		await expect(canvas.getByText("Your personal AI mentor.")).toBeVisible();
		await expect(canvas.getByText(/No study results are published yet/u)).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Who builds it" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^How research use works/u })).toBeVisible();
	},
});

export const IsLoading = meta.story({
	args: {
		projectManager: STORY_PROJECT_LEAD,
		contributors: { people: [], state: { status: "loading" } },
	},
});

export const IsError = meta.story({
	args: {
		projectManager: STORY_PROJECT_LEAD,
		contributors: {
			people: [],
			state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
});

export const NoContributors = meta.story({
	args: {
		projectManager: { ...PROJECT_LEAD, avatarUrl: "" },
		contributors: { people: [], state: { status: "ready" } },
	},
});

export const Mobile = meta.story({
	args: NoContributors.input.args,
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

export const DarkMode = meta.story({
	args: NoContributors.input.args,
	globals: { theme: "dark" },
});
