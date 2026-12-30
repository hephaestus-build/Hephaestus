import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { AdminWorkspaceView } from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";

import { AdminWorkspacesTable } from "./AdminWorkspacesTable";

const activeWorkspace: AdminWorkspaceView = {
	id: 1,
	workspaceSlug: "aet",
	displayName: "AET",
	status: "ACTIVE",
	accountLogin: "aet-org",
	providerType: "GITHUB",
	ownerLogin: "octocat",
	hasOwner: true,
	memberCount: 42,
	createdAt: new Date("2026-01-15T00:00:00Z"),
};

const suspendedWorkspace: AdminWorkspaceView = {
	id: 2,
	workspaceSlug: "intro-course",
	displayName: "Intro Course",
	status: "SUSPENDED",
	accountLogin: "ase/ios",
	providerType: "GITLAB",
	hasOwner: true,
	memberCount: 3,
	createdAt: new Date("2026-03-01T00:00:00Z"),
};

const closedWorkspace: AdminWorkspaceView = {
	...suspendedWorkspace,
	id: 5,
	workspaceSlug: "spring-school",
	displayName: "Spring School",
	accountLogin: "spring-school",
	providerType: "GITHUB",
	closingAt: new Date("2026-06-01T00:00:00Z"),
};

const deletedWorkspace: AdminWorkspaceView = {
	id: 3,
	workspaceSlug: "old-course",
	displayName: "Old Course",
	status: "PURGED",
	accountLogin: "old-course",
	hasOwner: false,
	memberCount: 0,
	createdAt: new Date("2025-10-01T00:00:00Z"),
};

const workspaces = [activeWorkspace, suspendedWorkspace, deletedWorkspace];

const meta = preview.meta({
	component: AdminWorkspacesTable,
	parameters: { layout: "padded" },
	args: {
		workspaces,
		state: { status: "ready" },
		hasSearch: false,
		onAppointOwner: fn(),
	},
});

/**
 * An active or suspended workspace opens its administration on the workspace settings, where an admin
 * can resume a suspended one. A workspace being deleted offers no action, and says so in its place.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Open administration of AET" })).toHaveAttribute(
			"href",
			"/w/aet/admin/settings",
		);
		const suspended = canvas.getByRole("row", { name: /Intro Course/u });
		await expect(
			within(suspended).getByRole("link", { name: "Open administration of Intro Course" }),
		).toHaveAttribute("href", "/w/intro-course/admin/settings");
		await expect(within(suspended).queryByRole("button")).toBeNull();
		// A workspace being deleted says why it offers no action, instead of showing dead buttons.
		const deleted = canvas.getByRole("row", { name: /Old Course/u });
		await expect(within(deleted).queryByRole("link")).toBeNull();
		await expect(within(deleted).queryByRole("button")).toBeNull();
		await expect(within(deleted).getByText("Available when active")).toBeVisible();
		// Statuses in words, never the constants the wire carries.
		await expect(canvas.getByText("Active")).toBeVisible();
		await expect(canvas.getByText("Suspended")).toBeVisible();
		await expect(canvas.getByText("Being deleted")).toBeVisible();
		await expect(within(suspended).getByText("ase/ios")).toBeVisible();
		await expect(within(suspended).getByText("GitLab")).toBeVisible();
		await expect(within(deleted).queryByText(/GitHub|GitLab/u)).toBeNull();
		await expect(canvas.queryByRole("columnheader", { name: "Provider" })).toBeNull();
		await expect(
			canvas.queryByText(/^(?:ACTIVE|SUSPENDED|PURGED|GITHUB|GITLAB)$/u),
		).not.toBeInTheDocument();
	},
});

/** A small suspended workspace shows its count as every other workspace does. */
export const FewMembers = meta.story({
	play: async ({ canvas }) => {
		const suspended = canvas.getByRole("row", { name: /Intro Course/u });
		await expect(within(suspended).getByText("3")).toBeVisible();
	},
});

/**
 * An account deletion removed the last owner of an active and of a closed workspace. The page counts
 * them, marks them, and offers the appointment of an owner. A suspended workspace that is not closed is
 * marked but offers no appointment, since it resumes first.
 */
export const WithoutOwner = meta.story({
	args: {
		workspaces: [
			activeWorkspace,
			{
				...activeWorkspace,
				id: 4,
				workspaceSlug: "lab",
				displayName: "Lab",
				ownerLogin: undefined,
				hasOwner: false,
			},
			{ ...suspendedWorkspace, hasOwner: false },
			{ ...closedWorkspace, hasOwner: false },
			deletedWorkspace,
		],
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("2 workspaces have no active owner")).toBeVisible();
		await expect(canvas.getByText(/Nobody can delete them or change who owns them/u)).toBeVisible();
		await expect(canvas.getAllByText("No active owner")).toHaveLength(3);
		await expect(
			canvas.queryByRole("button", { name: "Appoint owner of Intro Course" }),
		).not.toBeInTheDocument();
		await expect(
			canvas.queryByRole("button", { name: "Appoint owner of AET" }),
		).not.toBeInTheDocument();
		await expect(
			canvas.getByRole("button", { name: "Appoint owner of Spring School" }),
		).toBeEnabled();
		await userEvent.click(canvas.getByRole("button", { name: "Appoint owner of Lab" }));
		await expect(args.onAppointOwner).toHaveBeenCalledWith(
			expect.objectContaining({ workspaceSlug: "lab" }),
		);
	},
});

/** Someone uninstalled the GitHub App, so the workspace says that it is closed and not only suspended. */
export const Closed = meta.story({
	args: { workspaces: [closedWorkspace] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Closed")).toBeVisible();
		await expect(canvas.queryByText("Suspended")).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

export const Empty = meta.story({
	args: { workspaces: [] },
	play: async ({ canvas }) => {
		canvas.getByText("No workspaces yet");
	},
});

export const EmptyWithSearch = meta.story({
	args: { workspaces: [], hasSearch: true },
	play: async ({ canvas }) => {
		canvas.getByText("No workspaces match your search");
	},
});

/** A first read failed. Nothing is listed, and Retry asks again. */
export const LoadError = meta.story({
	args: {
		workspaces: [],
		state: {
			status: "error",
			error: { status: 503, detail: "The workspace directory is temporarily unavailable." },
			onRetry: fn(),
			pending: false,
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("We could not load workspaces");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.queryByRole("table")).not.toBeInTheDocument();
	},
});

/** The list was refused: it says so, offers no Retry, and lists no workspace to reach. */
export const Refused = meta.story({
	args: {
		workspaces: [],
		state: { status: "error", error: { status: 403 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		canvas.getByText("You do not have access to workspaces");
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
		await expect(canvas.queryByText("No workspaces yet")).not.toBeInTheDocument();
	},
});

/** A failed refresh keeps the workspaces last read, with their actions, under the failure. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("These workspaces may be out of date");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.getByRole("link", { name: "Open administration of AET" })).toBeVisible();
	},
});

export const RefreshRetrying = meta.story({
	args: {
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: true },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("link", { name: "Open administration of AET" })).toBeVisible();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
