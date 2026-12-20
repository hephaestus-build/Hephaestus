import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { LabelInfo, RepositoryInfo, TeamInfo } from "@/api/types.gen";

import { RepositoryCard } from "./RepositoryCard";

const meta = preview.meta({
	component: RepositoryCard,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
});

const repo: RepositoryInfo = {
	id: 100,
	name: "repo",
	nameWithOwner: "org/repo",
	htmlUrl: "https://github.com/org/repo",
	description: "A sample repository",
	hiddenFromContributions: false,
};

const team: TeamInfo = {
	id: 1,
	name: "Platform",
	hidden: false,
	membershipCount: 5,
	repoPermissionCount: 3,
	slug: "team-1",
	repositories: [repo],
	members: [],
	labels: [
		{
			id: 1,
			name: "bug",
			color: "d73a4a",
			repository: repo,
		},
	],
};

const catalog: LabelInfo[] = [
	{ id: 1, name: "bug", color: "d73a4a", repository: repo },
	{ id: 2, name: "feature", color: "a2eeef", repository: repo },
	{ id: 3, name: "docs", color: "0075ca", repository: repo },
];

export const Default = meta.story({
	args: {
		repository: repo,
		team,
		catalogLabels: catalog,
	},
});

/** The eye button saves the choice at once, so it says what it does. */
export const WithVisibilityToggle = meta.story({
	args: { repository: repo, team, catalogLabels: catalog, onToggleVisibility: fn() },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Hide org/repo from contributions" }),
		).toHaveAttribute("data-agent-confirm", "Hides or shows org/repo in the activity of its team.");
	},
});
