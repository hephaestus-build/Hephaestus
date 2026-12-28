import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";

import { mockMemberships, mockTeams } from "./fixtures";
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
		state: { status: "ready" },
		teamsState: { status: "ready" },
		workspaceSlug: "acme",
		showChoices: true,
		providerLabel: "GitHub",
		onFollowProvider: fn(),
		readerAccountId: "13",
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

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Manage people" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to People" })).toHaveAttribute(
			"href",
			"/w/acme/people",
		);
	},
});

/** The Review scope column only mirrors the setting, so the page points to where it changes. */
export const ReviewScopeChangesInReviewSettings = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "In review scope" })).toBeVisible();
		await expect(canvas.getByText("Members’ own settings still apply.")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Change review scope" })).toHaveAttribute(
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
		await expect(canvas.getByText("Couldn’t load teams")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.getByText("Alice Johnson")).toBeVisible();
		await expect(canvas.getByText("Diana Prince")).toBeVisible();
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
		await expect(canvas.getByText("Alice Johnson")).toBeVisible();
	},
});

export const Error = meta.story({
	args: {
		members: [],
		rowCount: 0,
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load members")).toBeVisible();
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

export const EditList = meta.story({
	args: { onBulkChange: fn() },
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit list" }));
		await userEvent.click(canvas.getByRole("checkbox", { name: "Select Alice Johnson" }));
		await userEvent.click(canvas.getByRole("button", { name: "Hide" }));
		await expect(args.onBulkChange).toHaveBeenCalledWith(
			[expect.objectContaining({ name: "Alice Johnson" })],
			{ kind: "visibility", hidden: true },
		);
	},
});

export const OnePerson = meta.story({
	args: {
		personName: "Alice Johnson",
		members: members.slice(0, 1),
		rowCount: 1,
		backLink: <a href="/w/acme/people/11" />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Back to Alice Johnson" })).toHaveAttribute(
			"href",
			"/w/acme/people/11",
		);
		await expect(canvas.queryByRole("searchbox")).toBeNull();
		await expect(canvas.getByText("No AI")).toBeVisible();
	},
});
