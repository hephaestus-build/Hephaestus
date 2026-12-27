import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { STORY_CONTRIBUTOR, STORY_CONTRIBUTORS } from "@/stories/people-story-data";

import { ContributorSection } from "./ContributorSection";

const meta = preview.meta({
	component: ContributorSection,
	parameters: { layout: "padded" },
});

export const Default = meta.story({
	args: {
		people: STORY_CONTRIBUTORS.slice(0, 4),
		state: { status: "ready" },
	},
});

export const IsLoading = meta.story({
	args: {
		people: [],
		state: { status: "loading" },
	},
});

export const IsError = meta.story({
	args: {
		people: [],
		state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not load the contributor list",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledOnce();
	},
});

export const NoContributors = meta.story({
	args: {
		people: [],
		state: { status: "ready" },
	},
	play: async ({ canvasElement }) => {
		await expect(canvasElement).toHaveTextContent(
			"Contributors — students, researchers and open-source contributors have built Hephaestus.",
		);
	},
});

export const SingleContributor = meta.story({
	args: {
		people: [STORY_CONTRIBUTOR],
		state: { status: "ready" },
	},
});

export const ManyContributors = meta.story({
	args: {
		people: STORY_CONTRIBUTORS,
		state: { status: "ready" },
	},
});
