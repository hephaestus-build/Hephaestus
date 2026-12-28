import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { AdminWorkspaceView } from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";
import {
	courseLedger,
	courseMonth,
	orbitDetails,
	pilotWorkspaces,
	serverHealth,
} from "@/stories/server-fixtures";
import { busyOperations, busyWorkspaces, pilotOperations } from "@/stories/server-operations";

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
	providerType: "GITHUB",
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
		await expect(within(deleted).getByRole("link", { name: "Old Course" })).toHaveAttribute(
			"href",
			"/admin/workspaces/3",
		);
		await expect(within(deleted).queryByRole("button")).toBeNull();
		await expect(within(deleted).getByText("Available when active")).toBeVisible();
		// Statuses and providers in words, never the constants the wire carries.
		await expect(canvas.getByText("Active")).toBeVisible();
		await expect(canvas.getByText("Suspended")).toBeVisible();
		await expect(canvas.getByText("Being deleted")).toBeVisible();
		await expect(canvas.getAllByText("GitHub")).toHaveLength(2);
		canvas.getByText("GitLab");
		await expect(
			canvas.queryByText(/^(?:ACTIVE|SUSPENDED|PURGED|GITHUB|GITLAB)$/u),
		).not.toBeInTheDocument();
	},
});

export const SmallMembership = meta.story({
	play: async ({ canvas }) => {
		const suspended = canvas.getByRole("row", { name: /Intro Course/u });
		await expect(within(suspended).getByRole("cell", { name: "3" })).toBeVisible();
	},
});

const sharedBudgets = pilotWorkspaces.map(({ id, workspaceSlug }) => {
	const ledger = courseLedger(workspaceSlug, courseMonth);
	return {
		workspaceSlug,
		spendUsd: ledger.instanceTotalCostUsd,
		capUsd:
			id === orbitDetails.workspace.id ? orbitDetails.usage.instanceMonthlyBudgetUsd : undefined,
		unchosen: serverHealth.unchosenBudgetWorkspaceIds.includes(id),
		verdict: ledger.unpricedEventCount > 0 ? ("UNVERIFIABLE" as const) : ("WITHIN" as const),
	};
});

const pilot = {
	workspaces: pilotWorkspaces,
	operations: pilotOperations,
	operationalStatus: serverHealth.workspaces,
	sharedBudgets,
};

export const Pilot = meta.story({
	args: pilot,
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", {
			name: /review requests in 30 days for Orbit Labs/u,
		});
		await userEvent.click(trigger);
		const dialog = await screen.findByRole("dialog", { name: "Reviews in Orbit Labs" });
		const table = within(dialog).getByRole("table", { name: "Daily reviews" });
		await expect(within(table).getAllByRole("rowheader")).toHaveLength(30);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
	},
});

export const Busy = meta.story({
	args: { ...pilot, workspaces: busyWorkspaces, operations: busyOperations },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("16 changes on hold · No review model assigned")).toBeVisible();
		await expect(canvas.getByText("4 changes on hold · Review budget exhausted")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Software Lab 40" })).toHaveAttribute(
			"href",
			"/admin/workspaces/40",
		);
	},
});

export const ActivityUnavailable = meta.story({
	args: { ...pilot, operations: null },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Could not check")).toHaveLength(pilotWorkspaces.length);
		await expect(canvas.queryByRole("button", { name: /review requests/u })).toBeNull();
	},
});

export const OperationalStatus = meta.story({
	args: {
		workspaces: [orbitDetails.workspace],
		operationalStatus: serverHealth.workspaces,
		sharedBudgets: [
			{
				workspaceSlug: orbitDetails.workspace.workspaceSlug,
				spendUsd: orbitDetails.usage.instanceTotalCostUsd,
				capUsd: orbitDetails.usage.instanceMonthlyBudgetUsd,
				unchosen: false,
				verdict: orbitDetails.usage.instanceBudgetVerdict,
			},
		],
	},
	play: async ({ canvas }) => {
		const row = canvas.getByRole("row", { name: /Orbit Labs/u });
		await expect(within(row).getByText("Slack · Refused")).toBeVisible();
		await expect(within(row).getByText("of $100")).toBeVisible();
		await expect(within(row).getByRole("link", { name: "Orbit Labs" })).toHaveAttribute(
			"href",
			"/admin/workspaces/1",
		);
	},
});

/**
 * An account deletion removed the last owner of an active and of a closed workspace. The page counts
 * them, marks them, and offers the appointment of an owner. A suspended workspace that is not closed is
 * marked but offers no appointment, since it resumes first.
 */
export const WithoutOwner = meta.story({
	args: { workspaces: [{ ...activeWorkspace, hasOwner: false, ownerLogin: undefined }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 workspace has no active owner")).toBeVisible();
	},
});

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
	args: pilot,
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

export const LimitReached = meta.story({
	args: {
		workspaces: [activeWorkspace],
		sharedBudgets: [
			{
				workspaceSlug: activeWorkspace.workspaceSlug,
				spendUsd: 50,
				capUsd: 50,
				unchosen: false,
				verdict: "EXHAUSTED",
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Limit reached" })).toHaveAttribute(
			"href",
			"/admin/workspaces/1#budget",
		);
	},
});
