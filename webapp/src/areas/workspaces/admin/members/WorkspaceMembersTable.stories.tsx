import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import type { WorkspaceMembership } from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";

import {
	memberAccount,
	membership,
	mockMemberships,
	mockTeams,
	multiProviderMember,
	ownerMember,
	unclaimedMember,
} from "./fixtures";

import { workspaceMemberRows } from "./workspace-members";
import { WorkspaceMembersTable } from "./WorkspaceMembersTable";

const members = workspaceMemberRows(mockMemberships);

type Scope = StoryContext["canvas"];

function rowOf(canvas: Scope, name: string): HTMLElement {
	const row = canvas.getByText(name, { selector: "div" }).closest("tr");
	if (row === null) {
		throw new Error(`No row for ${name}`);
	}
	return row;
}

const meta = preview.meta({
	component: WorkspaceMembersTable,
	parameters: {
		layout: "fullscreen",
	},
	args: {
		members,
		rowCount: members.length,
		teams: mockTeams,
		onToggleHidden: fn(),
		onRoleChange: fn(),
		onRemove: fn(),
		onAddBack: fn(),
		view: { q: "", team: "all", sort: "name", desc: false, page: 0, size: 10 },
		onViewChange: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("searchbox", { name: "Search members" })).toBeVisible();
		await expect(
			canvas.getByRole("button", { name: "Hide Alice Johnson from workspace activity" }),
		).toHaveAttribute("data-agent-confirm", "Hides or shows Alice Johnson in workspace activity.");
		// The sort lives in the URL, so a column is always sorted — and which one has to be legible
		// to a screen reader, not only to whoever can see the arrow.
		await expect(canvas.getByRole("columnheader", { name: "Name" })).toHaveAttribute(
			"aria-sort",
			"ascending",
		);
		await expect(canvas.getByRole("columnheader", { name: "Username" })).toHaveAttribute(
			"aria-sort",
			"none",
		);
	},
});

export const MultiProviderAccount = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { members: workspaceMemberRows([multiProviderMember]), rowCount: 1 },
	play: async ({ canvas }) => {
		const row = within(rowOf(canvas, "Alice Johnson"));
		await expect(row.getByText("alice")).toBeVisible();
		await expect(row.getByText("ajohnson")).toBeVisible();
		const identities = row.getByRole("list");
		await expect(identities.scrollWidth).toBeLessThanOrEqual(identities.clientWidth + 1);
		await expect(row.getByText("GitLab")).toBeVisible();
		await expect(canvas.getByText("Showing 1 of 1 member")).toBeVisible();
	},
});

export const UnclaimedAccount = meta.story({
	args: { members: workspaceMemberRows([unclaimedMember]), rowCount: 1 },
	play: async ({ canvas }) => {
		const row = within(rowOf(canvas, "Bob Smith"));
		await expect(row.getByText("Unclaimed")).toBeVisible();
		await expect(row.queryByText("Active")).not.toBeInTheDocument();
	},
});

const erinWhoLeft = membership(
	memberAccount("21", {
		displayName: "Erin Former",
		identities: [
			{
				reference: exampleReference({
					provider: "GITHUB",
					kind: "account",
					id: "erin",
					nativeLabel: "erin",
				}),
			},
		],
	}),
	{ leftAt: new Date("2026-06-30T12:00:00Z") },
);

/** A removed member keeps a row that says when they left, and the Actions menu adds them back. */
export const MemberWhoLeft = meta.story({
	args: { rowCount: 1, members: workspaceMemberRows([erinWhoLeft]) },
	play: async ({ args, canvas, userEvent }) => {
		const row = within(rowOf(canvas, "Erin Former"));
		await expect(row.getByText(/^Left /u)).toBeVisible();
		const actions = row.getByRole("button", { name: "Actions for Erin Former" });
		await userEvent.click(actions);
		const addBack = await screen.findByRole("menuitem", { name: "Add back to workspace" });
		await expect(screen.queryByRole("menuitem", { name: "Remove from workspace" })).toBeNull();
		await userEvent.click(addBack);
		await expect(args.onAddBack).toHaveBeenCalledWith(
			expect.objectContaining({ name: "Erin Former" }),
			actions,
		);
	},
});

/**
 * Review scope shows whether the workspace's review scope admits the member's work. It is the fact that
 * Review settings counts: with All eligible members, every eligible member is included.
 */
export const InReviewScope = meta.story({
	args: { members: workspaceMemberRows([unclaimedMember]), rowCount: 1 },
	play: async ({ canvas }) => {
		await expect(within(rowOf(canvas, "Bob Smith")).getByText("Included")).toBeVisible();
	},
});

/** A member whom the review scope does not admit: not selected, or not eligible for practice review. */
export const OutOfReviewScope = meta.story({
	args: {
		members: workspaceMemberRows([
			membership(unclaimedMember.account, {
				eligibleForPracticeReview: true,
				inReviewScope: false,
			}),
		]),
		rowCount: 1,
	},
	play: async ({ canvas }) => {
		await expect(within(rowOf(canvas, "Bob Smith")).getByText("Excluded")).toBeVisible();
	},
});

/** A workspace that does not publish public activity has no answers to show, so it has no column. */
export const NoPublicActivityPage = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("columnheader", { name: "Public activity" })).toBeNull();
	},
});

function answered(
	id: string,
	displayName: string,
	publicActivity: WorkspaceMembership["publicActivity"],
) {
	return membership(
		memberAccount(id, {
			displayName,
			identities: [
				{
					reference: exampleReference({
						provider: "GITHUB",
						kind: "account",
						id,
						nativeLabel: `login-${id}`,
					}),
				},
			],
		}),
		{ publicActivity },
	);
}

/** Where the workspace publishes, an admin sees who has not answered yet, and may follow up. */
export const PublicActivityNotAnswered = meta.story({
	args: {
		members: workspaceMemberRows([answered("31", "Grace Hopper", "NOT_ANSWERED")]),
		rowCount: 1,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Public activity" })).toBeVisible();
		const badge = within(rowOf(canvas, "Grace Hopper")).getByRole("button", {
			name: "Not answered yet: Grace Hopper",
		});
		await expect(badge).toHaveTextContent("Not answered yet");
		await expect(badge).toHaveAccessibleDescription(
			"They have not answered this workspace’s question.",
		);
	},
});

/** An admin sees each answer, so a member who chose to hide does not look like one who has not answered. */
export const PublicActivityAnswered = meta.story({
	args: {
		members: workspaceMemberRows([
			answered("31", "Grace Hopper", "SHOWN"),
			answered("32", "Hedy Lamarr", "HIDDEN"),
		]),
		rowCount: 2,
	},
	play: async ({ canvas }) => {
		await expect(
			within(rowOf(canvas, "Grace Hopper")).getByRole("button", { name: "Shown: Grace Hopper" }),
		).toBeVisible();
		await expect(
			within(rowOf(canvas, "Hedy Lamarr")).getByRole("button", {
				name: "Chose to hide: Hedy Lamarr",
			}),
		).toBeVisible();
	},
});

export const RoleChangePending = meta.story({
	args: { pendingRoleAccountId: unclaimedMember.account.id },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Role of Bob Smith" })).toBeDisabled();
		await expect(canvas.getByRole("combobox", { name: "Role of Alice Johnson" })).toBeEnabled();
		await expect(canvas.getByRole("combobox", { name: "Role of Alice Johnson" })).toHaveAttribute(
			"data-agent-hidden",
		);
	},
});

/** Remove asks first: the table hands the member and the menu, where focus returns, to the caller. */
export const RemoveMember = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const actions = canvas.getByRole("button", { name: "Actions for Bob Smith" });
		await userEvent.click(actions);
		const remove = await screen.findByRole("menuitem", { name: "Remove from workspace" });
		await expect(screen.queryByRole("menuitem", { name: "Add back to workspace" })).toBeNull();
		await userEvent.click(remove);
		await expect(args.onRemove).toHaveBeenCalledWith(
			expect.objectContaining({ name: "Bob Smith" }),
			actions,
		);
	},
});

/**
 * Only the members whose removal is in flight wait. Their menu button keeps focus, so focus can return
 * to it, but it does not open, so nothing fires twice; their role waits too.
 */
export const RemovalPending = meta.story({
	args: { removingAccountIds: new Set([unclaimedMember.account.id]) },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("combobox", { name: "Role of Bob Smith" })).toBeDisabled();
		await expect(canvas.getByRole("combobox", { name: "Role of Alice Johnson" })).toBeEnabled();
		const actions = canvas.getByRole("button", { name: "Actions for Bob Smith" });
		await expect(actions).toHaveAttribute("aria-busy", "true");
		await expect(actions).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(actions);
		await expect(screen.queryByRole("menu")).not.toBeInTheDocument();
	},
});

/** Leaving would lock the reader out of this page, so their own row offers no removal. */
export const OwnRowOffersNoRemoval = meta.story({
	args: { readerAccountId: multiProviderMember.account.id },
	play: async ({ canvas }) => {
		const own = within(rowOf(canvas, "Alice Johnson"));
		await expect(own.queryByRole("button", { name: /^Actions for/u })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Actions for Bob Smith" })).toBeEnabled();
	},
});

/** An admin manages admins and members only: an owner's row is read-only, and Owner is not offered. */
export const AdminCannotAssignOwner = meta.story({
	args: { assignableRoles: ["ADMIN", "MEMBER"] },
	play: async ({ args, canvas, userEvent }) => {
		const owner = within(rowOf(canvas, "Charlie Brown"));
		await expect(owner.queryByRole("combobox")).not.toBeInTheDocument();
		// Only an owner removes an owner, as only an owner changes one's role.
		await expect(owner.queryByRole("button", { name: /^Actions for/u })).toBeNull();
		await expect(owner.getByText("Owner")).toBeVisible();

		await userEvent.click(canvas.getByRole("combobox", { name: "Role of Alice Johnson" }));
		const member = await screen.findByRole("option", { name: "Member" });
		await expect(screen.queryByRole("option", { name: "Owner" })).not.toBeInTheDocument();
		await userEvent.click(member);
		await expect(args.onRoleChange).toHaveBeenCalledWith(
			expect.objectContaining({ name: "Alice Johnson" }),
			"MEMBER",
			canvas.getByRole("combobox", { name: "Role of Alice Johnson" }),
		);
	},
});

export const RoleFromTheProvider = meta.story({
	args: {
		members: workspaceMemberRows([unclaimedMember]),
		rowCount: 1,
		hasRoster: true,
		onFollowProvider: fn(),
	},
	play: async ({ canvas }) => {
		const row = within(rowOf(canvas, "Bob Smith"));
		await expect(row.getByText("From the connected roster")).toBeVisible();
		await expect(row.queryByRole("button", { name: /^Use roster role/u })).toBeNull();
	},
});

export const RoleSetInHephaestus = meta.story({
	args: {
		members: workspaceMemberRows([multiProviderMember]),
		rowCount: 1,
		hasRoster: true,
		onFollowProvider: fn(),
	},
	play: async ({ args, canvas, userEvent }) => {
		const row = within(rowOf(canvas, "Alice Johnson"));
		await expect(row.getByText("Set in Hephaestus")).toBeVisible();
		await expect(
			row.getByRole("button", { name: "Use roster role for Alice Johnson" }),
		).toHaveAttribute("data-agent-hidden");
		await userEvent.click(row.getByRole("button", { name: "Use roster role for Alice Johnson" }));
		await expect(args.onFollowProvider).toHaveBeenCalledWith(
			expect.objectContaining({ name: "Alice Johnson" }),
		);
	},
});

export const OwnerRoleSetInHephaestus = meta.story({
	args: {
		members: workspaceMemberRows([ownerMember]),
		rowCount: 1,
		hasRoster: true,
		onFollowProvider: fn(),
	},
	play: async ({ canvas }) => {
		const row = within(rowOf(canvas, "Charlie Brown"));
		await expect(row.getByText("Set in Hephaestus")).toBeVisible();
		// An owner's role is always set by a person, so it never follows the provider.
		await expect(row.queryByRole("button", { name: /^Use roster role/u })).toBeNull();
	},
});

export const FollowProviderPending = meta.story({
	args: {
		members: workspaceMemberRows([multiProviderMember]),
		rowCount: 1,
		hasRoster: true,
		onFollowProvider: fn(),
		pendingFollowAccountId: multiProviderMember.account.id,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Use roster role for Alice Johnson" }),
		).toHaveAttribute("aria-disabled", "true");
	},
});

export const NoProviderSetsRoles = meta.story({
	args: { hasRoster: false, onFollowProvider: fn() },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Set in Hephaestus")).toBeNull();
		await expect(canvas.queryByText(/^From /u)).toBeNull();
	},
});

export const FilteredByTeam = meta.story({
	args: {
		members: workspaceMemberRows([multiProviderMember]),
		rowCount: 1,
		view: { q: "", team: "3", sort: "name", desc: false, page: 0, size: 10 },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Alice Johnson", { selector: "div" })).toBeVisible();
		await expect(canvas.queryByText("Charlie Brown")).not.toBeInTheDocument();
		const filter = canvas.getByRole("combobox", { name: "Filter members by team" });
		await expect(within(filter).getByText("DevOps Team")).toBeVisible();
		await expect(within(filter).getByRole("img", { name: "Team" })).toBeVisible();
	},
});

export const AtTwoHundredPercentZoom = meta.story({
	globals: { viewport: { value: "zoom200" } },
	play: expectNoPageOverflow,
});

export const Loading = meta.story({
	args: {
		loading: true,
		members: [],
		rowCount: 0,
	},
});

/** A new search is on its way: the rows already read stay readable, and only the table says it is busy. */
export const Updating = meta.story({
	args: {
		updating: true,
		view: { q: "bob", team: "all", sort: "name", desc: false, page: 0, size: 10 },
	},
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "Workspace members" });
		await expect(table).toHaveAttribute("aria-busy", "true");
		await expect(within(rowOf(canvas, "Bob Smith")).getByText("Unclaimed")).toBeVisible();
		await expect(canvas.queryByText(/^Showing/u)).toBeNull();
		await canvas.findByText("Updating members…", {}, { timeout: 3000 });
		await expect(canvas.getByRole("status")).toHaveTextContent("Updating members…");
	},
});

export const Empty = meta.story({
	args: {
		members: [],
		rowCount: 0,
		loading: false,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This workspace has no members yet.")).toBeVisible();
	},
});

export const EmptyPage = meta.story({
	args: {
		members: [],
		rowCount: 2,
		view: { q: "", team: "all", sort: "name", desc: false, page: 9, size: 10 },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No members on this page")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Go to first page" })).toBeVisible();
	},
});

export const ReadOnly = meta.story({
	args: {
		onRoleChange: undefined,
		onToggleHidden: undefined,
		onRemove: undefined,
		onAddBack: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("combobox", { name: /^Role of/u })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: /^Actions for/u })).toBeNull();
		await expect(canvas.getByText("Owner")).toBeVisible();
	},
});

export const ManyMembers = meta.story({
	args: {
		rowCount: 50,
		members: workspaceMemberRows(
			Array.from({ length: 10 }, (_, i) =>
				membership(
					memberAccount(String(i + 100), {
						displayName: `User ${String(i + 1).padStart(2, "0")}`,
						identities: [
							{
								reference: exampleReference({
									provider: "GITHUB",
									kind: "account",
									id: `user${i + 1}`,
									nativeLabel: `user${i + 1}`,
								}),
							},
						],
					}),
				),
			),
		),
	},
});
