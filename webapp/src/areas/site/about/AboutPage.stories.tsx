import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { STORY_CONTRIBUTORS } from "@/stories/people-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { AboutPage } from "./AboutPage";
import { TEAM } from "./team";

const meta = preview.meta({
	component: AboutPage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: {
		reader: "member",
		people: {
			team: TEAM,
			contributors: STORY_CONTRIBUTORS,
			contributorsState: { status: "ready" },
		},
		build: { version: "0.74.0", commit: "cb544ad6fa0c1d2e3f405162738495a6b7c8d9e0" },
	},
	tags: ["page"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Version 0\.74\.0/u })).toHaveAttribute(
			"href",
			"https://github.com/hephaestus-build/Hephaestus/releases/tag/v0.74.0",
		);
		await expect(
			within(canvas.getByRole("navigation", { name: "More about this server" }))
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toEqual(["Privacy", "Imprint", "Accessibility"]);
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});

export const Staging = meta.story({
	args: { environmentName: "Staging" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Staging")).toBeVisible();
	},
});

/** A developer's own server names the branch of its checkout. Its commit may not be on GitHub yet. */
export const DevelopmentBuild = meta.story({
	args: {
		environmentName: "Local",
		build: {
			version: "Development build",
			branch: "feat/app-shell",
			commit: "cb544ad6fa0c1d2e3f405162738495a6b7c8d9e0",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("feat/app-shell")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /cb544ad/u })).toBeNull();
	},
});

/** A server that publishes Hephaestus in numbers links the page here, for people who are signed in too. */
export const WithNumbers = meta.story({
	args: { showPublicUsage: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Hephaestus in numbers" })).toHaveAttribute(
			"href",
			"/usage",
		);
	},
});

export const ContributorsLoading = meta.story({
	args: {
		people: { team: TEAM, contributors: [], contributorsState: { status: "loading" } },
	},
});

export const ContributorsFailed = meta.story({
	args: {
		people: {
			team: TEAM,
			contributors: [],
			contributorsState: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not load the contributor list",
		);
	},
});
