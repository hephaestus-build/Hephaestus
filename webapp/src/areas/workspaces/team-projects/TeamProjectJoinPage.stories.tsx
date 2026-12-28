import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	TeamProjectJoinPage,
	type TeamProjectJoinState,
	type TeamProjectJoinView,
} from "./TeamProjectJoinPage";

const team: TeamProjectJoinView = {
	teamId: "c1000000-0000-4000-8000-000000000001",
	name: "Team Lighthouse",
	workspace: { name: "Practice Lab", slug: "practice-lab" },
	disclosures: [
		"JOINING_MAKES_YOU_A_WORKSPACE_MEMBER",
		"TEAM_HISTORY_IS_SHARED",
		"TEAM_AI_RULE",
		"PERSONAL_CONVERSATIONS_STAY_PRIVATE",
	],
};

/** A parent that answers Join the way a route does: the outcome replaces the preview, and its button with it. */
function JoinFlow({ outcome }: { outcome: "joined" | "refused" | "reopen" }) {
	const [state, setState] = useState<TeamProjectJoinState>({
		status: "preview",
		team,
		onJoin: () => {
			setState(outcome === "joined" ? { status: "joined", team } : { status: outcome });
		},
	});
	return <TeamProjectJoinPage state={state} />;
}

const meta = preview.meta({
	component: TeamProjectJoinPage,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	args: { state: { status: "preview", team, onJoin: fn() } },
});

/**
 * The link leads to a team in a workspace that the person may not be a member of yet. The page names
 * both, and says that joining makes the person a member of the workspace. Nothing changes until the
 * person selects Join.
 */
export const Preview = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByText("Team Lighthouse")).toBeVisible();
		await expect(canvas.getByText("Practice Lab")).toBeVisible();
		await expect(canvas.getByText(/also join this workspace/u)).toBeVisible();
		await expect(canvas.getByText(/The workspace chooses the AI/u)).toBeVisible();
		await expect(canvas.getByText(/personal AI settings do not apply/u)).toBeVisible();
		await expect(
			canvas.getByText(/personal conversations with Hephaestus stay private/u),
		).toBeVisible();
		await expect(canvas.getByText(/stay with the team, except for your notes/u)).toBeVisible();
		// Only the person presses Join, so a browser assistant says what it does (ADR 0170 decision 3).
		await expect(canvas.getByRole("button", { name: "Join team project" })).toHaveAttribute(
			"data-agent-confirm",
			"Join this team project and its workspace.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Join team project" }));
		if (args.state.status === "preview") {
			await expect(args.state.onJoin).toHaveBeenCalledOnce();
		}
	},
});

export const Joining = meta.story({
	args: {
		state: {
			status: "preview",
			team,
			pending: true,
			onJoin: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Joining…" })).toBeVisible();
	},
});

/** The join failed in a way that trying again can fix, such as another change at the same time. */
export const JoinFailed = meta.story({
	args: {
		state: {
			status: "preview",
			team,
			joinProblem: { kind: "rejected", message: "Another change got in the way. Try again." },
			onJoin: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You did not join")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Join team project" })).toBeEnabled();
	},
});

/** A person who is a workspace member already: the server sends no membership fact, and the page shows none. */
export const WorkspaceMemberAlready = meta.story({
	args: {
		state: {
			status: "preview",
			team: { ...team, disclosures: team.disclosures.slice(1) },
			onJoin: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Practice Lab")).toBeVisible();
		await expect(canvas.queryByText(/also join this workspace/u)).toBeNull();
		await expect(canvas.getByRole("button", { name: "Join team project" })).toHaveAttribute(
			"data-agent-confirm",
			"Join this team project.",
		);
	},
});

/** No answer arrived, so the person may be a member already: the page says it could not confirm, and Join stays. */
export const JoinUnconfirmed = meta.story({
	args: {
		state: {
			status: "preview",
			team,
			joinProblem: { kind: "unconfirmed", message: "The server did not answer." },
			onJoin: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not confirm that you joined")).toBeVisible();
		await expect(canvas.queryByText("You did not join")).toBeNull();
		await expect(canvas.getByText(/only join once/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Join team project" })).toBeEnabled();
	},
});

export const Joined = meta.story({
	args: {
		state: { status: "joined", team },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "You joined the team" })).toBeVisible();
		await expect(canvas.getByText("You also joined this workspace.")).toBeVisible();
		await expect(canvas.getByText("Practice Lab")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open team project" })).toHaveAttribute(
			"href",
			"/w/practice-lab/team-projects/c1000000-0000-4000-8000-000000000001",
		);
		await expect(canvas.getByRole("link", { name: "Open workspace" })).toHaveAttribute(
			"href",
			"/w/practice-lab",
		);
		await expect(canvas.queryByRole("button", { name: "Join team project" })).toBeNull();
	},
});

/**
 * The server refused the link, and every refusal looks the same: an unknown, expired or revoked token,
 * or a team that the person cannot join.
 */
export const Refused = meta.story({
	args: { state: { status: "refused" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This link does not work")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Join team project" })).toBeNull();
	},
});

/**
 * This tab holds no usable token for this arrival, so the link itself may still work: the page asks for the
 * link again and claims nothing about it, and nothing about a join.
 */
export const Reopen = meta.story({
	args: { state: { status: "reopen" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Open the link again")).toBeVisible();
		await expect(canvas.getByText(/open the full link/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Join team project" })).toBeNull();
		await expect(canvas.queryByText("This link does not work")).toBeNull();
		await expect(canvas.queryByText(/You joined/u)).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Join a team project" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const LoadError = meta.story({
	args: {
		state: { status: "error", message: "The server did not answer.", onRetry: fn() },
	},
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});

/** A team that the server names with no facts: the page shows no empty fact list. */
export const NoFacts = meta.story({
	args: { state: { status: "preview", team: { ...team, disclosures: [] }, onJoin: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Team access" })).toBeNull();
	},
});

/** A newer server sends a fact that this client has no sentence for: the list shows the known facts and no empty line. */
export const UnknownFact = meta.story({
	args: {
		state: {
			status: "preview",
			team: {
				...team,
				disclosures: [
					"TEAM_HISTORY_IS_SHARED",
					// @ts-expect-error A value that a newer server could send.
					"A_FACT_FROM_A_NEWER_SERVER",
				],
			},
			onJoin: fn(),
		},
	},
	play: async ({ canvas }) => {
		const facts = canvas.getByRole("heading", {
			name: "Team access",
		}).nextElementSibling;
		await expect(facts?.querySelectorAll("li")).toHaveLength(1);
		await expect(canvas.getByText(/full history/u)).toBeVisible();
	},
});

/** Only facts this client cannot name: the page shows no fact list at all. */
export const OnlyUnknownFacts = meta.story({
	args: {
		state: {
			status: "preview",
			// @ts-expect-error A value that a newer server could send.
			team: { ...team, disclosures: ["A_FACT_FROM_A_NEWER_SERVER"] },
			onJoin: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Team access" })).toBeNull();
	},
});

export const LongTeamName = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		state: {
			status: "preview",
			team: {
				...team,
				name: "Interdisciplinary Accessibility Research Collective for Inclusive Interface Design",
			},
			onJoin: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Join team project" })).toBeVisible();
	},
});

/** The Join button leaves the page when the join succeeds, so focus moves to the result and a screen reader reads it. */
export const JoinMovesFocusToResult = meta.story({
	render: () => <JoinFlow outcome="joined" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Join team project" }));
		await expect(canvas.getByRole("heading", { name: "You joined the team" })).toHaveFocus();
	},
});

/** The link stops working between the preview and the join: the same move of focus. */
export const RefusedAfterJoinMovesFocus = meta.story({
	render: () => <JoinFlow outcome="refused" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Join team project" }));
		await expect(canvas.getByRole("heading", { name: "Join a team project" })).toHaveFocus();
	},
});

/** The preview gives way to the request to open the link again: the same move of focus. */
export const ReopenAfterPreviewMovesFocus = meta.story({
	render: () => <JoinFlow outcome="reopen" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Join team project" }));
		await expect(canvas.getByRole("heading", { name: "Join a team project" })).toHaveFocus();
		await expect(canvas.getByText("Open the link again")).toBeVisible();
	},
});

/** A name with no spaces breaks inside the 320 px reflow width instead of widening the page. */
export const UnbrokenNames = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		state: {
			status: "preview",
			team: {
				...team,
				name: "Interdisciplinary".repeat(6),
				workspace: { name: "Accessibility".repeat(8), slug: "practice-lab" },
			},
			onJoin: fn(),
		},
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("button", { name: "Join team project" })).toBeVisible();
		const page = canvasElement.ownerDocument.documentElement;
		const region = canvas
			.getByRole("region", { name: "Join a team project" })
			.getBoundingClientRect();
		await expect(region.left).toBeGreaterThan(0);
		await expect(region.right).toBeLessThan(page.clientWidth);
		await expect(page.scrollWidth).toBeLessThanOrEqual(page.clientWidth);
	},
});
