import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference, exampleTeam } from "@/stories/integrations/test-data";

import type { LabelInfo, RepositoryInfo, TeamInfo } from "@/api/types.gen";

import { RepositoryCard } from "./RepositoryCard";

const meta = preview.meta({
	component: RepositoryCard,
	parameters: { layout: "centered" },
});

const repo: RepositoryInfo = {
	id: 100,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "100",
		title: "org/repo",
		url: "https://github.com/org/repo",
	}),
	description: "A sample repository",
	hiddenFromContributions: false,
};

const team: TeamInfo = exampleTeam({
	id: 1,
	reference: exampleReference({ provider: "GITHUB", kind: "team", id: "1", title: "Platform" }),
	hidden: false,
	membershipCount: 5,
	repoPermissionCount: 3,
	slug: "team-1",
	repositories: [repo],
	members: [],
	labels: [
		{
			id: 1,
			reference: exampleReference({ provider: "GITHUB", kind: "scm.label", id: "1", title: "bug" }),
			color: "d73a4a",
			repository: repo,
		},
	],
});

const catalog: LabelInfo[] = [
	{
		id: 1,
		reference: exampleReference({ provider: "GITHUB", kind: "scm.label", id: "1", title: "bug" }),
		color: "d73a4a",
		repository: repo,
	},
	{
		id: 2,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "scm.label",
			id: "2",
			title: "feature",
		}),
		color: "a2eeef",
		repository: repo,
	},
	{
		id: 3,
		reference: exampleReference({ provider: "GITHUB", kind: "scm.label", id: "3", title: "docs" }),
		color: "0075ca",
		repository: repo,
	},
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
			canvas.getByRole("button", { name: "Hide org/repo · GitHub from contributions" }),
		).toHaveAttribute(
			"data-agent-confirm",
			"Hides or shows org/repo · GitHub in the activity of its team.",
		);
	},
});

export const Unavailable = meta.story({
	args: {
		repository: { ...repo, reference: { availability: "UNAVAILABLE" } },
		team,
		catalogLabels: catalog,
		onToggleVisibility: fn(),
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("A sample repository")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByText("bug")).toBeNull();
	},
});
