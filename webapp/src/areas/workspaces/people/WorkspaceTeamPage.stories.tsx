import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { ActivityWeeklySummary } from "@/areas/work/activity/ActivityWeeklySummary";
import { ManageButton } from "@/components/patterns/page/ManagePage";
import { Section } from "@/components/patterns/page/Section";
import { readyOverview, OVERVIEW } from "@/stories/activity-story-data";
import { orbitTeams } from "@/stories/work-and-people-story-data";
import { teamReviews, TeamReviews } from "./ReviewCoverage";
import { rosterWork, reviewActivity } from "./team-roster-fixtures";
import { WorkspaceTeamPage } from "./WorkspaceTeamPage";

const team = orbitTeams[0] ?? {
	id: 21,
	slug: "telemetry",
	name: "Telemetry",
	members: [],
	labels: [],
	repositories: [],
	hidden: false,
	membershipCount: 0,
	repoPermissionCount: 0,
};

const meta = preview.meta({
	component: WorkspaceTeamPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		workspaceSlug: "orbit",
		memberWork: rosterWork,
		state: { status: "ready", team, subteams: [] },
	},
});
export const Team = meta.story();
export const RecentWork = meta.story({
	args: {
		activity: (
			<>
				<h2>Recent work</h2>
				<p>Keep sampling stable when a worker restarts</p>
			</>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Recent work" })).toBeVisible();
		await expect(canvas.getByText("Keep sampling stable when a worker restarts")).toBeVisible();
	},
});
export const WithSettings = meta.story({
	args: {
		manage: true,
		settings: {
			changeTeam: fn(),
			changeRepository: fn(),
			addLabel: fn(),
			removeLabel: fn(),
			savingTeam: false,
		},
	},
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Hide team" }));
		await expect(args.settings?.changeTeam).toHaveBeenCalledWith(true);
	},
});
export const NoMembers = meta.story({
	args: {
		state: { status: "ready", team: { ...team, members: [], membershipCount: 0 }, subteams: [] },
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Failed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});
export const Mobile = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Admin = meta.story({
	args: {
		manageButton: <ManageButton render={<a href={`/w/orbit/teams/${team.id}/manage`} />} />,
		activity: (
			<>
				<Section title="Project activity by week">
					<ActivityWeeklySummary
						providerType="GITHUB"
						state={readyOverview(OVERVIEW)}
						week={{ onChange: fn() }}
					/>
				</Section>
				<Section title="Hephaestus reviews of members’ work">
					<TeamReviews
						workspaceSlug="orbit"
						reviews={teamReviews(team.members, rosterWork, reviewActivity)}
					/>
				</Section>
			</>
		),
	},
});
