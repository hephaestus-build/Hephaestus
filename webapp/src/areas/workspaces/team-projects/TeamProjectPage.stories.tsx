import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { SubmittedVersions } from "@/areas/workspaces/team-place/SubmittedVersions";

import { LeaveTeamProject } from "./LeaveTeamProject";
import { TeamProjectPage } from "./TeamProjectPage";

const retry = fn();

const meta = preview.meta({
	component: TeamProjectPage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	decorators: [withStandardPage],
	args: {
		state: {
			status: "ready",
			team: {
				name: "Wayfinding",
				members: [{ displayName: "Ada Lovelace" }, { displayName: "Alan Turing" }],
			},
		},
		teamsLink: <a href="#teams" />,
		reviewsLink: <a href="#reviews" />,
		versions: (
			<SubmittedVersions
				state={{ status: "ready", versions: [] }}
				versionLink={() => <a href="#version" />}
				reviewLink={() => <a href="#review" />}
				requestReview={() => <span />}
				withdraw={() => <span />}
			/>
		),
		leave: <LeaveTeamProject teamName="Wayfinding" onLeave={fn()} />,
	},
});

/** Who is in the team, what it submitted, the way to its reviews, and the way out. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "2 members" })).toBeVisible();
		await expect(canvas.getByRole("heading", { level: 1, name: "Team Wayfinding" })).toBeVisible();
		await expect(canvas.getByRole("list", { name: "2 members" })).toHaveTextContent(
			"Ada LovelaceAlan Turing",
		);
		await expect(canvas.getByRole("link", { name: "Open reviews" })).toBeVisible();
		await expect(canvas.getByRole("region", { name: "Submitted versions" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Leave team" })).toBeVisible();
	},
});

/** The team's name is not known yet, so the page offers nothing that belongs to the team. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Team project" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Leave team" })).toBeNull();
		await expect(canvas.queryByRole("link", { name: "Open reviews" })).toBeNull();
		await expect(canvas.queryByRole("region", { name: "Submitted versions" })).toBeNull();
	},
});

export const LoadError = meta.story({
	args: {
		state: {
			status: "error",
			error: new globalThis.Error("Network error"),
			pending: false,
			onRetry: retry,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load this team")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});

/** A long team name and a long member name wrap at 320 px. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		state: {
			status: "ready",
			team: {
				name: "Orientierungssystem-für-das-Hauptgebäude-und-die-Bibliothek",
				members: [{ displayName: "Maximiliane-Alexandra-von-Musterhausen-Beispielstadt" }],
			},
		},
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
