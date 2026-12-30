import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference, exampleTeam } from "@/stories/integrations/test-data";

import type { TeamInfo } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";
import { recordScrollIntoView } from "@/stories/motion-preference";
import { storyAvatar } from "@/stories/people-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { TeamsPage } from "./TeamsPage";

const mockTeams: TeamInfo[] = [
	exampleTeam({
		id: 1,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "team",
			id: "1",
			title: "Frontend",
			url: "https://github.com/orgs/example/teams/frontend",
		}),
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
				reference: exampleReference({
					provider: "GITHUB",
					kind: "person",
					id: "1",
					nativeLabel: "johndoe",
					title: "John Doe",
					url: "https://github.com/johndoe",
					avatarUrl: storyAvatar(1),
				}),
			},
			{
				id: 2,
				login: "janedoe",
				reference: exampleReference({
					provider: "GITHUB",
					kind: "person",
					id: "2",
					nativeLabel: "janedoe",
					title: "Jane Doe",
					url: "https://github.com/janedoe",
					avatarUrl: storyAvatar(2),
				}),
			},
		],
		hidden: false,
	}),
	exampleTeam({
		id: 2,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "team",
			id: "2",
			title: "Backend",
			url: "https://github.com/orgs/example/teams/backend",
		}),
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
				reference: exampleReference({
					provider: "GITHUB",
					kind: "person",
					id: "3",
					nativeLabel: "bobsmith",
					title: "Bob Smith",
					url: "https://github.com/bobsmith",
					avatarUrl: storyAvatar(3),
				}),
			},
		],
		hidden: false,
	}),
	exampleTeam({
		id: 3,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "team",
			id: "3",
			title: "DevOps",
			url: "https://github.com/orgs/example/teams/devops",
		}),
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
	}),
	exampleTeam({
		id: 4,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "team",
			id: "4",
			title: "Hidden Team",
			url: "https://github.com/orgs/example/teams/hidden",
		}),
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
				reference: exampleReference({
					provider: "GITHUB",
					kind: "person",
					id: "4",
					nativeLabel: "hiddenuser",
					title: "Hidden User",
					url: "https://github.com/hiddenuser",
					avatarUrl: storyAvatar(4),
				}),
			},
		],
		hidden: true,
	}),
	exampleTeam({
		id: 5,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "team",
			id: "5",
			title: "Platform",
			url: "https://github.com/orgs/example/teams/platform",
		}),
		description: "Shared platform engineering",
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
				reference: exampleReference({
					provider: "GITHUB",
					kind: "person",
					id: "5",
					nativeLabel: "plat-dev",
					title: "Platform Dev",
					url: "https://github.com/plat-dev",
					avatarUrl: storyAvatar(5),
				}),
			},
		],
		hidden: false,
	}),
];

const meta = preview.meta({
	component: TeamsPage,
	tags: ["page"],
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
		await expect(canvas.getByRole("heading", { level: 2, name: /Frontend/u })).toBeVisible();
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
		await expect(canvas.getByRole("heading", { level: 2, name: /Frontend/u })).toBeVisible();
	},
});

export const MobileHierarchy = meta.story({
	args: {
		teams: mockTeams.map((team) =>
			team.id === 5
				? {
						...team,
						reference: exampleReference({
							kind: "team",
							provider: "GITHUB",
							id: "5",
							title: "Developer experience and platform enablement",
						}),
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
		await followTeamLink(canvas.getByRole("heading", { name: /Platform/u }), "smooth");
	},
});

export const TeamLinkUnderReducedMotion = meta.story({
	...TeamLinkGlides.input,
	beforeEach: teamScroll.beforeEach(true),
	play: async ({ canvas }) => {
		// The root scroll-behavior e2e test proves that auto jumps under reduced motion.
		await followTeamLink(canvas.getByRole("heading", { name: /Platform/u }), "auto");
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
