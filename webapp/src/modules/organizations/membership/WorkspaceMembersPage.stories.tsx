import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { memberLabels } from "@/modules/organizations/membership/member-labels";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";

import { mockMemberships, mockTeams } from "@/mocks/fixtures/members";
import { workspaceMemberRows } from "./workspace-members";
import { WorkspaceMembersPage } from "./WorkspaceMembersPage";

const members = workspaceMemberRows(mockMemberships);

const meta = preview.meta({
	component: WorkspaceMembersPage,
	parameters: {
		layout: "fullscreen",
	},
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		identityLabels: memberLabels,
		state: { status: "ready" },
		teamsState: { status: "ready" },
		workspaceSlug: "acme",
		members,
		rowCount: members.length,
		teams: mockTeams,
		onToggleHidden: fn(),
		onRoleChange: fn(),
		onRemove: fn(),
		onAddBack: fn(),
		view: { q: "", team: "all", sort: "name", desc: false, page: 0, size: 10 },
		onViewChange: fn(),
		pageLinks: { getHref: (page) => `?page=${page - 1}` },
	},
});

export const Default = meta.story();

/** The Review scope column only mirrors the setting, so the page points to where it changes. */
export const ReviewScopeChangesInReviewSettings = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Review scope" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Change in review settings" })).toHaveAttribute(
			"href",
			"/w/acme/admin/practices/review?section=automated-review#review-scope-heading",
		);
	},
});

export const Loading = meta.story({
	args: {
		members: [],
		rowCount: 0,
		teams: [],
		state: { status: "loading" },
		teamsState: { status: "loading" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Workspace members" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByText("No members found")).not.toBeInTheDocument();
	},
});

export const Empty = meta.story({
	args: {
		members: [],
		rowCount: 0,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This workspace has no members yet.")).toBeVisible();
	},
});

export const TeamsUnavailable = meta.story({
	args: {
		members,
		teams: [],
		teamsState: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load teams")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.getByText("Alice Johnson", { selector: "div" })).toBeVisible();
		await expect(canvas.getByText("Diana Prince", { selector: "div" })).toBeVisible();
	},
});

export const TeamsRefused = meta.story({
	args: {
		members,
		teams: [],
		teamsState: { status: "error", error: { status: 403 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You do not have access to teams")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
		await expect(canvas.getByText("Alice Johnson", { selector: "div" })).toBeVisible();
	},
});

export const Error = meta.story({
	args: {
		members: [],
		rowCount: 0,
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load members")).toBeVisible();
		await expect(canvas.queryByText("No members found")).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

export const RetryPending = meta.story({
	args: {
		members: [],
		rowCount: 0,
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: true },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const NoTeams = meta.story({
	args: {
		members: workspaceMemberRows(mockMemberships),
		teams: [],
	},
});

export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
		await expectTablesScrollInPlace();
	},
});

const invitation = { status: "ready", replace: fn(), revoke: fn() } as const;
export const NoInvitation = meta.story({ args: { invitation } });
export const InvitationLoading = meta.story({ args: { invitation: { status: "loading" } } });
export const InvitationError = meta.story({
	args: { invitation: { status: "error", retry: fn() } },
});
export const InvitationPending = meta.story({
	args: { invitation: { ...invitation, pending: "replace" } },
});
const copy = fn();
export const InvitationReady = meta.story({
	args: { invitation: { ...invitation, copy } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Copy link" }));
		await expect(copy).toHaveBeenCalledOnce();
	},
});
