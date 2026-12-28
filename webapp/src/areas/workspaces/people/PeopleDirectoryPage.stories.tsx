import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { StatefulPatch } from "@/stories/stateful";

import { ExceptionStrip } from "@/components/patterns/page/ExceptionStrip";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { orbitPeople, orbitTeams } from "@/stories/work-and-people-story-data";
import { PeopleDirectoryPage } from "./PeopleDirectoryPage";
import { reviewActivity, rosterActivity, rosterWork } from "./team-roster-fixtures";
import { TeamRoster } from "./TeamRoster";

const meta = preview.meta({
	component: PeopleDirectoryPage,
	render: (args) => (
		<StatefulPatch
			initial={{
				showAll: args.showAll,
				search: args.search,
				team: args.team,
				teamSearch: args.teamSearch,
			}}
		>
			{(filters, update) => (
				<PeopleDirectoryPage
					{...args}
					{...filters}
					people={args.people.filter(
						(person) =>
							(filters.team === undefined ||
								(filters.team === "none"
									? person.teams.length === 0
									: person.teams.some((team) => String(team.id) === filters.team))) &&
							[person.name, person.login].some(
								(text) => text?.toLowerCase().includes(filters.search.toLowerCase()) === true,
							),
					)}
					onShowAll={(showAll) => {
						args.onShowAll?.(showAll);
						update({ showAll, team: undefined, search: "" });
					}}
					onTeam={(team) => {
						update({ team });
						args.onTeam(team);
					}}
					onSearch={(search) => {
						update({ search });
						args.onSearch(search);
					}}
					onTeamSearch={(teamSearch) => {
						update({ teamSearch });
						args.onTeamSearch(teamSearch);
					}}
					onReset={() => {
						update({ team: undefined, search: "" });
						args.onReset();
					}}
				/>
			)}
		</StatefulPatch>
	),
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
		teamSearch: "",
		page: 0,
		pageCount: 1,
		pageLinks: { getHref: (page) => `?page=${page - 1}` },
		onSearch: fn(),
		onTeam: fn(),
		onTeamSearch: fn(),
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
		await userEvent.click(canvas.getByRole("radio", { name: "Teams" }));
		await expect(args.onShowAll).toHaveBeenCalledWith(false);
		await expect(canvas.queryByRole("table", { name: "People" })).toBeNull();
		await userEvent.click(canvas.getByRole("radio", { name: "All people" }));
		await expect(canvas.getByText(/requested changes/u)).toBeVisible();
	},
});

export const Admin = meta.story({
	args: {
		teamWork: (
			<TeamRoster
				workspaceSlug="orbit"
				teams={orbitTeams}
				activity={{ status: "ready", people: rosterActivity }}
				open={{ status: "ready", work: rosterWork }}
				coverage={{ status: "ready", members: reviewActivity }}
				period={{ kind: "preset", preset: "90d" }}
				updating={false}
				search=""
				onSearch={fn()}
				onPeriodChange={fn()}
			/>
		),
		exceptions: (
			<ExceptionStrip
				groups={[
					{
						label: "Not signed in yet",
						count: 1,
						names: "Hugo Laurent",
						render: <a href="/w/orbit/people/manage?choice=NOT_SIGNED_IN" />,
					},
					{
						label: "No AI",
						count: 1,
						names: "Sam Lindqvist",
						render: <a href="/w/orbit/people/manage?choice=NO_AI" />,
					},
					{
						label: "No team",
						count: 1,
						names: "Theo Marsh",
						render: <a href="/w/orbit/people/manage?team=none" />,
					},
				]}
			/>
		),
		manage: <a href="/w/orbit/people/manage" />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Manage" })).toHaveAttribute(
			"href",
			"/w/orbit/people/manage",
		);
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
	args: { showAll: true },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
