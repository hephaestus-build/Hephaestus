import { fn } from "storybook/test";
import preview from "#.storybook/preview";

import { STORY_CONTRIBUTORS, STORY_PROJECT_LEAD } from "@/stories/people-story-data";

import { AboutTeamSection } from "./AboutTeamSection";

const meta = preview.meta({
	component: AboutTeamSection,
	parameters: {
		layout: "centered",
	},
});

export const Default = meta.story({
	args: {
		projectManager: STORY_PROJECT_LEAD,
		contributors: { people: STORY_CONTRIBUTORS.slice(0, 2), state: { status: "ready" } },
	},
});

export const IsLoading = meta.story({
	args: {
		...Default.input.args,
		contributors: { people: [], state: { status: "loading" } },
	},
});

export const IsError = meta.story({
	args: {
		...Default.input.args,
		contributors: {
			people: [],
			state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
});

export const NoContributors = meta.story({
	args: {
		...Default.input.args,
		contributors: { people: [], state: { status: "ready" } },
	},
});
