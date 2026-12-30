import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference, exampleTeam } from "@/stories/integrations/test-data";

import type { TeamInfo } from "@/api/types.gen";

import { TeamCard } from "./TeamCard";

/**
 * TeamCard shows a team's basic info and a slot for repositories/children.
 * Use it to present a team header with visibility controls.
 */
const meta = preview.meta({
	component: TeamCard,
	parameters: { layout: "centered" },
	args: {
		team: exampleTeam({
			id: 1,
			reference: exampleReference({
				provider: "GITHUB",
				kind: "team",
				id: "1",
				title: "Platform Team",
			}),
			hidden: false,
			membershipCount: 1,
			repoPermissionCount: 0,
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
			repositories: [
				{
					id: 101,
					reference: exampleReference({
						provider: "GITHUB",
						kind: "scm.repository",
						id: "101",
						title: "org/repo",
						url: "https://github.com/org/repo",
					}),
					hiddenFromContributions: false,
				},
			],
			labels: [],
		}) satisfies TeamInfo,
	},
});

export const Default = meta.story({
	args: {
		onToggleVisibility: fn(),
		children: <div className="text-sm text-muted-foreground">Repositories/children slot</div>,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Hide Platform Team · GitHub from workspace activity" }),
		).toHaveAttribute(
			"data-agent-confirm",
			"Hides or shows Platform Team · GitHub in workspace activity.",
		);
	},
});

export const Hidden = meta.story({
	args: {
		team: exampleTeam({
			id: 1,
			reference: exampleReference({
				provider: "GITHUB",
				kind: "team",
				id: "1",
				title: "Platform Team",
			}),
			hidden: true,
			membershipCount: 0,
			repoPermissionCount: 0,
			slug: "team-1",
			members: [],
			repositories: [],
			labels: [],
		}) satisfies TeamInfo,

		onToggleVisibility: fn(),
	},
});
