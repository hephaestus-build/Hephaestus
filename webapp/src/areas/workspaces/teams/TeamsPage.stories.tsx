import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import type { TeamInfo } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";
import { recordScrollIntoView } from "@/stories/motion-preference";
import { storyAvatar } from "@/stories/people-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { TeamsPage } from "./TeamsPage";

const mockTeams: TeamInfo[] = [
	{
		id: 1,
		name: "Frontend",
		description: "",
		htmlUrl: "https://github.com/orgs/example/teams/frontend",
		organization: "example",
		privacy: "SECRET",
		membershipCount: 2,
		repoPermissionCount: 0,
		slug: "team-1",
		parentId: undefined,
		repositories: [],
		labels: [],
		members: [
			{
				id: 1,
				login: "johndoe",
				name: "John Doe",
				avatarUrl: storyAvatar(1),
				htmlUrl: "https://github.com/johndoe",
			},
			{
				id: 2,
				login: "janedoe",
				name: "Jane Doe",
				avatarUrl: storyAvatar(2),
				htmlUrl: "https://github.com/janedoe",
			},
		],
		hidden: false,
	},
	{
		id: 2,
		name: "Backend",
		description: "",
		htmlUrl: "https://github.com/orgs/example/teams/backend",
		organization: "example",
		privacy: "SECRET",
		membershipCount: 1,
		repoPermissionCount: 0,
		slug: "team-2",
		parentId: undefined,
		repositories: [],
		labels: [],
		members: [
			{
				id: 3,
				login: "bobsmith",
				name: "Bob Smith",
				avatarUrl: storyAvatar(3),
				htmlUrl: "https://github.com/bobsmith",
			},
		],
		hidden: false,
	},
	{
		id: 3,
		name: "DevOps",
		description: "",
		htmlUrl: "https://github.com/orgs/example/teams/devops",
		organization: "example",
		privacy: "SECRET",
		membershipCount: 0,
		repoPermissionCount: 0,
		slug: "team-3",
		parentId: undefined,
		repositories: [],
		labels: [],
		members: [],
		hidden: false,
	},
	{
		id: 4,
		name: "Hidden Team",
		description: "",
		htmlUrl: "https://github.com/orgs/example/teams/hidden",
		organization: "example",
		privacy: "SECRET",
		membershipCount: 1,
		repoPermissionCount: 0,
		slug: "team-4",
		parentId: 2,
		repositories: [],
		labels: [],
		members: [
			{
				id: 4,
				login: "hiddenuser",
				name: "Hidden User",
				avatarUrl: storyAvatar(4),
				htmlUrl: "https://github.com/hiddenuser",
			},
		],
		hidden: true,
	},
	{
		id: 5,
		name: "Platform",
		description: "Shared platform engineering",
		htmlUrl: "https://github.com/orgs/example/teams/platform",
		organization: "example",
		privacy: "SECRET",
		membershipCount: 1,
		repoPermissionCount: 0,
		slug: "team-5",
		parentId: 3,
		repositories: [],
		labels: [],
		members: [
			{
				id: 5,
				login: "plat-dev",
				name: "Platform Dev",
				avatarUrl: storyAvatar(5),
				htmlUrl: "https://github.com/plat-dev",
			},
		],
		hidden: false,
	},
];

const meta = preview.meta({
	component: TeamsPage,
	tags: ["autodocs"],
	parameters: {
		layout: "fullscreen",
	},
	decorators: [withStandardPage],
});

export const WithTeams = meta.story({
	args: {
		teams: mockTeams,
		state: { status: "ready" },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("See members grouped by team and explore their activity."),
		).toBeVisible();
	},
});

export const Loading = meta.story({
	args: {
		teams: [],
		state: { status: "loading" },
	},
});

export const Empty = meta.story({
	args: {
		teams: [],
		state: { status: "ready" },
	},
});

/** The team list could not be read: the page says so and offers a retry, never "No teams yet". */
export const Failed = meta.story({
	args: {
		teams: [],
		state: { status: "error", error: new Error("Network down"), onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load teams")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.queryByText(/No teams yet/u)).not.toBeInTheDocument();
	},
});

/** A refresh failed: the teams already read stay, under the failure and its retry. */
export const RefreshFailed = meta.story({
	args: {
		teams: mockTeams,
		state: {
			status: "ready",
			refresh: { pending: false, error: new Error("Network down"), onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh teams")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.getByRole("heading", { level: 2, name: "Frontend" })).toBeVisible();
	},
});

/** The same teams remain visible while the requested retry is still reading. */
export const RetryingRefresh = meta.story({
	args: {
		teams: mockTeams,
		state: {
			status: "ready",
			refresh: { error: new Error("Network down"), onRetry: fn(), pending: true },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("heading", { level: 2, name: "Frontend" })).toBeVisible();
	},
});

export const MobileHierarchy = meta.story({
	args: {
		teams: mockTeams.map((team) =>
			team.id === 5
				? {
						...team,
						name: "Developer experience and platform enablement",
					}
				: team,
		),
		state: { status: "ready" },
	},
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

const teamScroll = recordScrollIntoView();

export const TeamLinkGlides = meta.story({
	...WithTeams.input,
	beforeEach: teamScroll.beforeEach(false),
	decorators: [
		(Story) => (
			<div role="group" aria-label="Teams viewport" className="h-60 overflow-y-auto">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		await followTeamLink(canvas.getByRole("heading", { name: "Platform" }), "smooth");
	},
});

export const TeamLinkUnderReducedMotion = meta.story({
	...TeamLinkGlides.input,
	beforeEach: teamScroll.beforeEach(true),
	play: async ({ canvas }) => {
		// The root scroll-behavior e2e test proves that auto jumps under reduced motion.
		await followTeamLink(canvas.getByRole("heading", { name: "Platform" }), "auto");
	},
});

async function followTeamLink(heading: HTMLElement, behavior: ScrollBehavior) {
	const target = heading.closest<HTMLElement>("#team-5");
	const viewport = heading.closest<HTMLElement>('[aria-label="Teams viewport"]');
	if (target === null || viewport === null) {
		throw new Error("The link target and its scroll viewport must be present");
	}

	await expect(heading.getBoundingClientRect().top).toBeGreaterThan(
		viewport.getBoundingClientRect().bottom,
	);
	const originalUrl = window.location.href;
	try {
		// Deliver the URL change an anchor creates, without the browser's own anchor scroll.
		window.history.replaceState(window.history.state, "", "#team-5");
		window.dispatchEvent(new HashChangeEvent("hashchange"));
		await expect(teamScroll.behaviorsFor(target)).toEqual([behavior]);
		await waitFor(async () => {
			const view = viewport.getBoundingClientRect();
			const box = heading.getBoundingClientRect();
			await expect(box.top).toBeGreaterThanOrEqual(view.top);
			await expect(box.bottom).toBeLessThanOrEqual(view.bottom);
		});
	} finally {
		window.history.replaceState(window.history.state, "", originalUrl);
	}
}
