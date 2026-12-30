import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference, exampleTeam } from "@/stories/integrations/test-data";

import type { LabelInfo, RepositoryInfo, TeamInfo } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { TeamSetupPage, type TeamSetupPageProps } from "./TeamSetupPage";

const hephaestusRepo: RepositoryInfo = {
	id: 1,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "1",
		title: "org/hephaestus",
		url: "https://github.com/org/hephaestus",
	}),
	hiddenFromContributions: false,
};

const webAppRepo: RepositoryInfo = {
	id: 2,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "2",
		title: "org/web-app",
		url: "https://github.com/org/web-app",
	}),
	hiddenFromContributions: false,
};

const serverRepo: RepositoryInfo = {
	id: 3,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "3",
		title: "org/server",
		url: "https://github.com/org/server",
	}),
	hiddenFromContributions: false,
};

const bugLabel: LabelInfo = {
	id: 101,
	reference: exampleReference({ provider: "GITHUB", kind: "scm.label", id: "101", title: "bug" }),
	color: "d73a4a",
	repository: hephaestusRepo,
};
const helpWantedLabel: LabelInfo = {
	id: 103,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.label",
		id: "103",
		title: "help wanted",
	}),
	color: "008672",
	repository: hephaestusRepo,
};
const goodFirstIssueLabel: LabelInfo = {
	id: 104,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.label",
		id: "104",
		title: "good first issue",
	}),
	color: "7057ff",
	repository: serverRepo,
};

const teams: TeamInfo[] = [
	exampleTeam({
		id: 1,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "team",
			id: "1",
			title: "Frontend",
			url: "https://github.com/orgs/org/teams/frontend",
		}),
		organization: "org",
		privacy: "SECRET",
		membershipCount: 2,
		repoPermissionCount: 2,
		slug: "team-1",
		hidden: false,
		repositories: [hephaestusRepo, webAppRepo],
		labels: [bugLabel, helpWantedLabel],
		members: [
			{
				id: 1,
				login: "sarah",
				reference: exampleReference({
					provider: "GITHUB",
					kind: "person",
					id: "1",
					nativeLabel: "sarah",
					title: "Sarah",
					url: "https://github.com/sarah",
				}),
			},
			{
				id: 2,
				login: "alex",
				reference: exampleReference({
					provider: "GITHUB",
					kind: "person",
					id: "2",
					nativeLabel: "alex",
					title: "Alex",
					url: "https://github.com/alex",
				}),
			},
		],
	}),
	exampleTeam({
		id: 2,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "team",
			id: "2",
			title: "Backend",
			url: "https://github.com/orgs/org/teams/backend",
		}),
		organization: "org",
		privacy: "SECRET",
		membershipCount: 1,
		repoPermissionCount: 2,
		slug: "team-2",
		hidden: false,
		parentId: 1,
		repositories: [serverRepo],
		labels: [goodFirstIssueLabel],
		members: [
			{
				id: 3,
				login: "jamie",
				reference: exampleReference({
					provider: "GITHUB",
					kind: "person",
					id: "3",
					nativeLabel: "jamie",
					title: "Jamie",
					url: "https://github.com/jamie",
				}),
			},
		],
	}),
	exampleTeam({
		id: 3,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "team",
			id: "3",
			title: "QA",
			url: "https://github.com/orgs/org/teams/qa",
		}),
		organization: "org",
		privacy: "SECRET",
		membershipCount: 0,
		repoPermissionCount: 1,
		slug: "team-3",
		hidden: true,
		parentId: 1,
		repositories: [webAppRepo],
		labels: [],
		members: [],
	}),
];

function Teams(args: TeamSetupPageProps) {
	const [search, setSearch] = useState(args.search);
	return (
		<TeamSetupPage
			{...args}
			search={search}
			onSearchChange={(next) => {
				setSearch(next);
				args.onSearchChange(next);
			}}
		/>
	);
}

const meta = preview.meta({
	component: TeamSetupPage,
	render: (args) => <Teams key={args.search} {...args} />,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	argTypes: {
		teams: { control: false },
	},
	args: {
		state: { status: "ready" },
		teams,
		onHideTeam: fn(),
		onToggleRepositoryVisibility: fn(),
		onAddLabelToTeam: fn(),
		onRemoveLabelFromTeam: fn(),
		search: "",
		onSearchChange: fn(),
	},
});

/**
 * The page says what it decides: what counts in workspace activity, not what gets reviewed. A hidden
 * team is shown again from the same place.
 */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText(
				"Choose which teams, groups, repositories and projects count in workspace activity. Use labels to limit which issues and code changes count.",
			),
		).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: "Show QA · GitHub in workspace activity" }),
		);
		await expect(args.onHideTeam).toHaveBeenCalledWith(3, false);
	},
});
export const NoMatches = meta.story({
	args: { search: "unknown team" },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Try a different search.")).toBeVisible();
		const search = canvas.getByRole("searchbox", { name: "Search teams" });
		await userEvent.click(canvas.getByRole("button", { name: "Clear search" }));
		await expect(search).toHaveFocus();
		await expect(search).toHaveValue("");
		await expect(canvas.getByRole("heading", { name: /Frontend/u })).toBeVisible();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" }, teams: [] } });

export const Empty = meta.story({
	args: { teams: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This workspace has no teams.")).toBeVisible();
	},
});

/** A read that never succeeded says so, and never claims the workspace has no teams. */
export const Failed = meta.story({
	args: {
		teams: [],
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load teams")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.queryByText("No teams found")).toBeNull();
	},
});

export const RetryPending = meta.story({
	args: {
		teams: [],
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: true },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A failed refresh keeps the last teams and their controls, says so, and offers Retry. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh teams")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.getByRole("heading", { name: /Frontend/u })).toBeVisible();
		await expect(
			canvas.getByRole("button", { name: "Configure labels for org/hephaestus · GitHub" }),
		).toBeEnabled();
	},
});

export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

export const SameNameOnDifferentServers = meta.story({
	args: {
		teams: ["code.example.org", "git.example.org"].map((host, i) =>
			exampleTeam({
				id: i + 1,
				slug: `platform-${i}`,
				hidden: false,
				membershipCount: 0,
				repoPermissionCount: 1,
				reference: exampleReference({
					provider: "GITLAB",
					kind: "team",
					id: String(i + 1),
					title: "Platform",
					host,
					noun: { one: "group", many: "groups" },
				}),
				members: [],
				labels: [],
				repositories: [
					{
						id: i + 1,
						hiddenFromContributions: false,
						reference: exampleReference({
							provider: "GITLAB",
							kind: "scm.repository",
							id: String(i + 1),
							title: "platform/web",
							host,
						}),
					},
				],
			}),
		),
	},
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(
			canvas.getByRole("button", {
				name: /^Hide platform\/web .*git\.example\.org from contributions/u,
			}),
		);
		await expect(args.onToggleRepositoryVisibility).toHaveBeenCalledWith(2, 2, true);
	},
});
