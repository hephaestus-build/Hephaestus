import { expect, fn, spyOn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { STORY_CONTRIBUTORS } from "@/stories/people-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { hoursBefore } from "@/stories/story-clock";

import { AboutPage } from "./AboutPage";
import { TEAM } from "./team";

const commit = "cb544ad6fa0c1d2e3f405162738495a6b7c8d9e0";
const startedAt = hoursBefore(3).toISOString();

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
		build: { version: "0.74.0", commit, startedAt },
	},
	tags: ["page"],
});

export const Default = meta.story({
	name: "Production",
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Report a bug/u })).toHaveAttribute(
			"href",
			"https://github.com/hephaestus-build/Hephaestus/issues/new?template=bug.yml",
		);
		await expect(canvas.getByRole("link", { name: "send feedback" })).toHaveAttribute(
			"href",
			expect.stringContaining("sendFeedback=true"),
		);
		await expect(canvas.getByRole("button", { name: "Copy version details" })).toBeVisible();
		await expect(canvas.queryByText(/^Started/u)).toBeNull();
		await expect(canvas.getByRole("link", { name: /^Version 0\.74\.0/u })).toHaveAttribute(
			"href",
			"https://github.com/hephaestus-build/Hephaestus/releases/tag/v0.74.0",
		);
		await expect(
			within(canvas.getByRole("navigation", { name: "Related pages" }))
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
	args: { environmentName: "Staging", build: { version: "nightly", commit, startedAt } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Staging")).toBeVisible();
		const write = spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
		try {
			await userEvent.click(canvas.getByRole("button", { name: "Copy version details" }));
			await expect(write).toHaveBeenCalledWith(
				`Hephaestus nightly (Staging)\nCommit: https://github.com/hephaestus-build/Hephaestus/commit/${commit}`,
			);
			await userEvent.keyboard("{Escape}");
		} finally {
			write.mockRestore();
		}
	},
});

export const Preview = meta.story({
	args: {
		environmentName: "Preview",
		reader: "signed-out",
		build: { version: "0.0.0-development", commit, startedAt },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Commit cb544ad/u })).toHaveAttribute(
			"href",
			`https://github.com/hephaestus-build/Hephaestus/commit/${commit}`,
		);
		await expect(canvas.queryByRole("link", { name: /^Version/u })).toBeNull();
		await expect(canvas.queryByRole("link", { name: "send feedback" })).toBeNull();
		await expect(canvas.queryByRole("navigation", { name: "Related pages" })).toBeNull();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		environmentName: "Local",
		build: {
			version: "Development build",
			branch: "feat/describe-how-to-set-up-a-workspace-for-a-course",
		},
	},
	play: async () => expectNoPageOverflow(),
});

/** A developer's own server names the branch of its checkout. Its commit may not be on GitHub yet. */
export const Local = meta.story({
	args: {
		environmentName: "Local",
		build: {
			version: "Development build",
			branch: "feat/app-shell",
			commit,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /feat\/app-shell/u })).toHaveAttribute(
			"href",
			"https://github.com/hephaestus-build/Hephaestus/pulls?q=is%3Apr%20head%3Afeat%2Fapp-shell",
		);
		await expect(canvas.queryByRole("link", { name: /cb544ad/u })).toBeNull();
	},
});

export const WithStatistics = meta.story({
	args: { showPublicUsage: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Statistics" })).toHaveAttribute(
			"href",
			"/usage",
		);
	},
});

export const NoContributors = meta.story({
	args: {
		people: { team: TEAM, contributors: [], contributorsState: { status: "ready" } },
		build: { version: "0.74.0" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Contributors" })).toBeNull();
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
