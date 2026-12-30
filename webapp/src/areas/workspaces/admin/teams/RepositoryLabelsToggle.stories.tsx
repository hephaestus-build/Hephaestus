import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference, exampleTeam } from "@/stories/integrations/test-data";

import type { LabelInfo, RepositoryInfo, TeamInfo } from "@/api/types.gen";

import { RepositoryLabelsToggle } from "./RepositoryLabelsToggle";

const meta = preview.meta({
	component: RepositoryLabelsToggle,
	parameters: { layout: "centered" },
});

const mockRepo: RepositoryInfo = {
	id: 100,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "100",
		title: "org/repo",
		url: "https://github.com/org/repo",
	}),
	hiddenFromContributions: false,
};

const mockTeam: TeamInfo = exampleTeam({
	id: 1,
	reference: exampleReference({ provider: "GITHUB", kind: "team", id: "1", title: "Team Alpha" }),
	hidden: false,
	membershipCount: 0,
	repoPermissionCount: 0,
	slug: "team-1",
	repositories: [mockRepo],
	members: [],
	labels: [
		{
			id: 1,
			reference: exampleReference({ provider: "GITHUB", kind: "scm.label", id: "1", title: "bug" }),
			color: "d73a4a",
			repository: mockRepo,
		},
	],
});

const catalog: LabelInfo[] = [
	{
		id: 1,
		reference: exampleReference({ provider: "GITHUB", kind: "scm.label", id: "1", title: "bug" }),
		color: "d73a4a",
		repository: mockRepo,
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
		repository: mockRepo,
	},
	{
		id: 3,
		reference: exampleReference({ provider: "GITHUB", kind: "scm.label", id: "3", title: "docs" }),
		color: "0075ca",
		repository: mockRepo,
	},
];

export const Default = meta.story({
	args: {
		team: { ...mockTeam, labels: [] },
		repository: mockRepo,
		catalogLabels: catalog,
		onAddLabel: fn(),
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add bug label" }));
		await expect(args.onAddLabel).toHaveBeenCalledWith(mockTeam.id, 1);
	},
});

export const WithFilter = meta.story({
	args: {
		team: mockTeam,
		repository: mockRepo,
		catalogLabels: catalog.filter((label) => label.id !== 1),
		onAddLabel: fn(),
		onRemoveLabel: fn(),
	},
	play: async ({ args, canvas, userEvent }) => {
		const active = canvas.getByRole("button", { name: "Remove bug label" });
		await expect(active).toHaveAttribute("aria-pressed", "true");
		await userEvent.click(active);
		await expect(args.onRemoveLabel).toHaveBeenCalledWith(mockTeam.id, 1);
	},
});
export const NoLabels = meta.story({
	args: { team: { ...mockTeam, labels: [] }, repository: mockRepo, catalogLabels: [] },
});

export const AnotherConnection = meta.story({
	args: {
		team: mockTeam,
		repository: mockRepo,
		catalogLabels: [
			{
				id: 7,
				reference: exampleReference({
					provider: "GITHUB",
					kind: "scm.label",
					id: "7",
					title: "in review",
					sourceKey: "other",
				}),
				color: "1d76db",
				repository: mockRepo,
			},
		],
		onAddLabel: fn(),
		onRemoveLabel: fn(),
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Add in review label" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Remove bug label" })).toBeEnabled();
	},
});

export const Unavailable = meta.story({
	args: {
		team: mockTeam,
		repository: { ...mockRepo, reference: { availability: "UNAVAILABLE" } },
		catalogLabels: catalog,
		onAddLabel: fn(),
		onRemoveLabel: fn(),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Labels unavailable.")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
