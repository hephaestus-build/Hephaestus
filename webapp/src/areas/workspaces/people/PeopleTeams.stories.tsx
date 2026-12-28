import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { orbitTeams } from "@/stories/work-and-people-story-data";

import { PeopleTeams } from "./PeopleTeams";

const meta = preview.meta({
	component: PeopleTeams,
	decorators: [withStandardPage],
	args: { workspaceSlug: "orbit", teams: orbitTeams, search: "", onSearch: fn() },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Telemetry" })).toHaveAttribute(
			"href",
			"/w/orbit/teams/21",
		);
		await expect(canvas.getByRole("link", { name: /^Mina Sato/u })).toHaveAttribute(
			"href",
			"/w/orbit/people/scm-10",
		);
		await expect(canvas.getByRole("link", { name: "See people without a team" })).toHaveAttribute(
			"href",
			expect.stringContaining("team=none"),
		);
	},
});

export const Hidden = meta.story({
	args: { teams: orbitTeams.map((team) => ({ ...team, hidden: team.name === "Telemetry" })) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hidden", { exact: true })).toBeVisible();
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
