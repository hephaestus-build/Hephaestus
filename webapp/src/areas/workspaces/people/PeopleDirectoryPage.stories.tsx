import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { orbitPeople, orbitTeams } from "@/stories/work-and-people-story-data";
import { PeopleDirectoryPage } from "./PeopleDirectoryPage";

const meta = preview.meta({
	component: PeopleDirectoryPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		workspaceSlug: "orbit",
		people: orbitPeople,
		teams: orbitTeams,
		state: { status: "ready" },
		teamsState: { status: "ready" },
		search: "",
		grouped: false,
		page: 0,
		pageCount: 1,
		pageLinks: { getHref: (page) => `?page=${page - 1}` },
		onSearch: fn(),
		onTeam: fn(),
		onGroup: fn(),
		onShowAll: fn(),
		onReset: fn(),
	},
});

export const Directory = meta.story({
	args: { showAll: true },
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByRole("link", { name: /^Alex Rivera/u })).toHaveAttribute(
			"href",
			"/w/orbit/people/7",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Group by team" }));
		await expect(args.onGroup).toHaveBeenCalledWith(true);
	},
});

export const Teams = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByRole("link", { name: /^Alex Rivera/u })).toHaveAttribute(
			"href",
			"/w/orbit/people/scm-7",
		);
		await expect(canvas.getByRole("link", { name: "Telemetry" })).toHaveAttribute(
			"href",
			"/w/orbit/teams/21",
		);
		await expect(canvas.queryByRole("table", { name: "People" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("radio", { name: "All people" }));
		await expect(args.onShowAll).toHaveBeenCalledWith(true);
	},
});

export const Grouped = meta.story({ args: { grouped: true } });

export const Large = meta.story({
	args: { people: orbitPeople.slice(0, 5), pageCount: 60, showAll: true },
});

export const Empty = meta.story({ args: { people: [], teams: [] } });
export const NoMatches = meta.story({ args: { people: [], search: "night" } });
export const Loading = meta.story({
	args: { people: [], teams: [], state: { status: "loading" } },
});
export const Failed = meta.story({
	args: {
		people: [],
		showAll: true,
		state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
	},
});

export const PeopleWithoutTeams = meta.story({
	args: { teams: [], people: orbitPeople.map((person) => ({ ...person, teams: [] })) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "People" })).toBeVisible();
		await expect(canvas.queryByRole("columnheader", { name: "Teams" })).not.toBeInTheDocument();
	},
});

export const Mobile = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
