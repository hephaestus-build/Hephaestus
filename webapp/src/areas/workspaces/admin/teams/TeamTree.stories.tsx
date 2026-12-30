import { fn } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference, exampleTeam } from "@/stories/integrations/test-data";

import type { LabelInfo, RepositoryInfo, TeamInfo } from "@/api/types.gen";

import { TeamTree } from "./TeamTree";

const meta = preview.meta({
	component: TeamTree,
	parameters: { layout: "centered" },
});

const repoA: RepositoryInfo = {
	id: 100,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "100",
		title: "org/api",
		url: "https://github.com/org/api",
	}),
	hiddenFromContributions: false,
};
const repoB: RepositoryInfo = {
	id: 101,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "101",
		title: "org/web",
		url: "https://github.com/org/web",
	}),
	hiddenFromContributions: false,
};
const bug: LabelInfo = {
	id: 1,
	reference: exampleReference({ provider: "GITHUB", kind: "scm.label", id: "1", title: "bug" }),
	color: "d73a4a",
	repository: repoA,
};

const child: TeamInfo = exampleTeam({
	id: 2,
	reference: exampleReference({ provider: "GITHUB", kind: "team", id: "2", title: "Frontend" }),
	hidden: false,
	membershipCount: 0,
	repoPermissionCount: 0,
	slug: "team-2",
	repositories: [repoB],
	labels: [],
	members: [],
});

const parent: TeamInfo = exampleTeam({
	id: 1,
	reference: exampleReference({ provider: "GITHUB", kind: "team", id: "1", title: "Platform" }),
	hidden: false,
	membershipCount: 1,
	repoPermissionCount: 1,
	slug: "team-1",
	members: [
		{
			id: 10,
			login: "alice",
			reference: exampleReference({
				provider: "GITHUB",
				kind: "person",
				id: "10",
				nativeLabel: "alice",
				title: "Alice",
				url: "https://github.com/alice",
			}),
		},
	],
	repositories: [repoA],
	labels: [bug],
});

const childrenMap = new Map<number, TeamInfo[]>([[1, [child]]]);
const displaySet = new Set<number>([1, 2]);

export const Default = meta.story({
	args: {
		team: parent,
		childrenMap,
		displaySet,
		getCatalogLabels: (repo: RepositoryInfo) => (repo.id === 100 ? [bug] : []),
		onToggleVisibility: fn(),
		onToggleRepositoryVisibility: fn(),
	},
});
