import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { ADA, ALAN, EMPTY_TEAM, GRACE, OFFERED, PRACTICES, WAYFINDING } from "./fixtures";
import { TeamProjectsPage } from "./TeamProjectsPage";

const meta = preview.meta({
	component: TeamProjectsPage,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: {
			status: "ready",
			teams: [WAYFINDING, EMPTY_TEAM],
			workspaceMembers: [ADA, ALAN, GRACE],
			practices: PRACTICES,
		},
		mentor: { enabled: true, pending: false, onChange: fn() },
		onCreate: fn(),
		onAddMember: fn(),
		onRemoveMember: fn(),
		onRemoveTeam: fn(),
		onOfferSetup: fn(),
		onWithdrawSetup: fn(),
	},
	decorators: [
		(Story) => (
			<div className="max-w-2xl">
				<Story />
			</div>
		),
	],
});

/** Each team with its members, never its content, and the line that a removal acts at once. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("A member you remove loses access to the team at once."),
		).toBeVisible();
		const wayfinding = canvas.getByRole("article", { name: "Team Wayfinding" });
		await expect(wayfinding).toHaveTextContent("2 members");
		await expect(canvas.getByText("No members yet. Add one below.")).toBeVisible();
	},
});

/** Removing a member asks first: the route opens the confirmation. */
export const RemoveMember = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Remove Alan Turing from Team Wayfinding" }),
		);
		await expect(args.onRemoveMember).toHaveBeenCalledWith(WAYFINDING, ALAN);
	},
});

/** A team draws only from current workspace members who are not in it yet, and only Add to team adds one. */
export const AddMember = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("combobox", { name: "Choose a member to add to Team Wayfinding" }),
		);
		// The list opens in a portal, outside the canvas.
		const grace = await screen.findByRole("option", { name: "Grace Hopper (ghopper)" });
		await expect(screen.queryByRole("option", { name: "Alan Turing" })).toBeNull();
		await userEvent.click(grace);
		await expect(args.onAddMember).not.toHaveBeenCalled();
		const wayfinding = within(canvas.getByRole("article", { name: "Team Wayfinding" }));
		await userEvent.click(wayfinding.getByRole("button", { name: "Add to team" }));
		await expect(args.onAddMember).toHaveBeenCalledWith(WAYFINDING, GRACE.accountId);
	},
});

/** Creating: the button says so at once. */
export const Creating = meta.story({
	args: { creating: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Creating…" })).toBeVisible();
	},
});

export const CreateTeamProject = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: "Team project name" }), "Library");
		await userEvent.click(canvas.getByRole("button", { name: "Create team project" }));
		await expect(args.onCreate).toHaveBeenCalledWith("Library");
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading", rows: 2 } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("article")).toBeNull();
	},
});

export const Error = meta.story({
	args: {
		state: { pending: false, status: "error", error: new globalThis.Error("Network error") },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Team projects could not load")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", teams: [], workspaceMembers: [ADA], practices: PRACTICES } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No team projects yet" })).toBeVisible();
	},
});

/** With the team mentor off there are no team projects to create, and the page says how to start. */
export const MentorOff = meta.story({
	args: {
		state: { status: "off", list: { status: "ready", teams: [] } },
		mentor: { enabled: false, pending: false, onChange: fn() },
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("heading", { name: "The team mentor is off" })).toBeVisible();
		await expect(canvas.queryByRole("textbox", { name: "Team project name" })).toBeNull();
		const toggle = canvas.getByRole("switch", { name: "Team mentor" });
		await expect(toggle).not.toBeChecked();
		await userEvent.click(toggle);
		await expect(args.mentor.onChange).toHaveBeenCalledWith(true);
		// The switch shows the saved value until the route saves the change.
		await expect(toggle).not.toBeChecked();
	},
});

/** With the team mentor off an admin can still take access away, but gives none. */
export const MentorOffWithTeams = meta.story({
	args: {
		state: { status: "off", list: { status: "ready", teams: [WAYFINDING, EMPTY_TEAM] } },
		mentor: { enabled: false, pending: false, onChange: fn() },
	},
	play: async ({ args, canvas }) => {
		const team = within(canvas.getByRole("article", { name: "Team Wayfinding" }));
		await expect(team.queryByRole("combobox")).toBeNull();
		await expect(team.queryByRole("button", { name: "Offer a review setup" })).toBeNull();
		await userEvent.click(
			team.getByRole("button", { name: "Remove Alan Turing from Team Wayfinding" }),
		);
		await expect(args.onRemoveMember).toHaveBeenCalledWith(WAYFINDING, ALAN);
		await userEvent.click(team.getByRole("button", { name: "Remove team project" }));
		await expect(args.onRemoveTeam).toHaveBeenCalledWith(WAYFINDING);
	},
});

/** A failed read of the teams does not hide that the team mentor is off. */
export const MentorOffWithFailedTeams = meta.story({
	args: {
		state: {
			status: "off",
			list: {
				status: "error",
				error: new TypeError("Failed to fetch"),
				pending: false,
				onRetry: fn(),
			},
		},
		mentor: { enabled: false, pending: false, onChange: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "The team mentor is off" })).toBeVisible();
		await expect(canvas.getByText("Team projects could not load")).toBeVisible();
	},
});

export const MentorOffWhileTeamsLoad = meta.story({
	args: {
		state: { status: "off", list: { status: "loading", rows: 2 } },
		mentor: { enabled: false, pending: false, onChange: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "The team mentor is off" })).toBeVisible();
	},
});

/** Turning the team mentor off is one click, the reverse of turning it on. */
export const TurnMentorOff = meta.story({
	play: async ({ args, canvas }) => {
		const toggle = canvas.getByRole("switch", { name: "Team mentor" });
		await expect(toggle).toBeChecked();
		await userEvent.click(toggle);
		await expect(args.mentor.onChange).toHaveBeenCalledWith(false);
	},
});

/** While the setting saves, the switch takes no second change. */
export const MentorSaving = meta.story({
	args: { mentor: { enabled: true, pending: true, onChange: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Team mentor" })).toBeDisabled();
	},
});

/** Before the workspace's setting is known, the page shows no switch rather than a guess. */
export const SettingUnknown = meta.story({
	args: { state: { status: "loading", rows: 2 }, mentor: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("switch")).toBeNull();
	},
});

/** Each team shows its own change in flight and its own failure, whatever the other teams do. */
export const ChangesToSeveralTeams = meta.story({
	args: {
		pendingTeamIds: new Set([WAYFINDING.id]),
		failedTeamIds: new Set([EMPTY_TEAM.id]),
	},
	play: async ({ canvas }) => {
		const wayfinding = within(canvas.getByRole("article", { name: "Team Wayfinding" }));
		await expect(wayfinding.getByRole("button", { name: "Remove team project" })).toBeDisabled();
		const empty = within(canvas.getByRole("article", { name: `Team ${EMPTY_TEAM.name}` }));
		await expect(
			empty.getByText("Your last change to this team was not saved. Try again."),
		).toBeVisible();
		await expect(empty.getByRole("button", { name: "Remove team project" })).toBeEnabled();
	},
});

/** A team with an offered setup shows its practices, and a team without one offers it. */
export const ReviewSetups = meta.story({
	args: {
		state: {
			status: "ready",
			teams: [OFFERED, EMPTY_TEAM],
			workspaceMembers: [ADA, ALAN, GRACE],
			practices: PRACTICES,
		},
	},
	play: async ({ args, canvas }) => {
		const offered = within(canvas.getByRole("article", { name: "Team Wayfinding" }));
		await expect(offered.getByText("Board clarity")).toBeVisible();
		await userEvent.click(offered.getByRole("button", { name: "Withdraw review setup" }));
		await expect(args.onWithdrawSetup).toHaveBeenCalledWith(OFFERED);
		const bare = within(canvas.getByRole("article", { name: "Team Canteen" }));
		await userEvent.click(bare.getByRole("button", { name: "Offer a review setup" }));
		await expect(args.onOfferSetup).toHaveBeenCalledWith(EMPTY_TEAM);
	},
});
