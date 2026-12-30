import { expect, fn, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { GitHubInstallation } from "@/api/types.gen";
import { STORY_NOW } from "@/stories/story-clock";

import { AdminGitHubInstallationsTable } from "./AdminGitHubInstallationsTable";

const at = new Date(STORY_NOW);

const pending: GitHubInstallation = {
	installationId: 101,
	accountLogin: "octo-org",
	accountType: "ORGANIZATION",
	status: "PENDING",
	waitsFor: "APPROVAL",
	joinsWorkspace: false,
	receivedAt: at,
};

const declined: GitHubInstallation = {
	installationId: 102,
	accountLogin: "mona",
	accountType: "USER",
	status: "DECLINED",
	joinsWorkspace: false,
	receivedAt: at,
	decidedAt: at,
};

const adopted: GitHubInstallation = {
	installationId: 103,
	accountLogin: "design-lab",
	accountType: "ORGANIZATION",
	status: "ADOPTED",
	joinsWorkspace: false,
	receivedAt: at,
	decidedAt: at,
	workspaceSlug: "design-lab",
};

/** A personal account's adopted installation whose workspace was deleted: its login is removed. */
const removedPersonalAccount: GitHubInstallation = {
	installationId: 105,
	accountType: "USER",
	status: "ADOPTED",
	joinsWorkspace: false,
	receivedAt: at,
	decidedAt: at,
};

const adoptedWorkspaceDeleted: GitHubInstallation = {
	installationId: 104,
	accountLogin: "old-course",
	accountType: "ORGANIZATION",
	status: "ADOPTED",
	joinsWorkspace: false,
	receivedAt: at,
	decidedAt: at,
};

const meta = preview.meta({
	component: AdminGitHubInstallationsTable,
	parameters: { layout: "padded" },
	args: {
		installations: [pending, declined, adopted, adoptedWorkspaceDeleted, removedPersonalAccount],
		state: { status: "ready" },
		deciding: new Set<number>(),
		onAdopt: fn(),
		onDecline: fn(),
	},
});

/**
 * A waiting installation can be adopted or declined. A declined one can still be adopted. An adopted one opens
 * its workspace, or says that its workspace is deleted.
 */
export const Default = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Adopt the installation on octo-org" }),
		);
		await expect(args.onAdopt).toHaveBeenCalledWith(pending);
		await userEvent.click(
			canvas.getByRole("button", { name: "Decline the installation on octo-org" }),
		);
		await expect(args.onDecline).toHaveBeenCalledWith(pending);

		const declinedRow = canvas.getByRole("row", { name: /mona/u });
		await expect(
			within(declinedRow).getByRole("button", { name: "Adopt the installation on mona" }),
		).toBeEnabled();
		await expect(within(declinedRow).queryByRole("button", { name: /Decline/u })).toBeNull();

		await expect(
			canvas.getByRole("link", { name: "Open workspace for design-lab" }),
		).toHaveAttribute("href", "/w/design-lab");
		const deletedRow = canvas.getByRole("row", { name: /old-course/u });
		await expect(within(deletedRow).getByText("Workspace deleted")).toBeVisible();
		await expect(within(deletedRow).queryByRole("button")).toBeNull();

		const removedRow = canvas.getByRole("row", { name: /Removed personal account/u });
		await expect(within(removedRow).getByText("Workspace deleted")).toBeVisible();
		// Statuses and account types in words, never the constants the wire carries.
		canvas.getByText("Waiting for approval");
		await expect(canvas.queryByText("Already has a workspace")).toBeNull();
		within(declinedRow).getByText("Personal account");
		await expect(
			canvas.queryByText(/^(?:PENDING|DECLINED|ADOPTED|USER|ORGANIZATION)$/u),
		).toBeNull();
	},
});

/**
 * An installation on an account that already has a workspace needs no approval. The row says so, because adopting
 * it continues that workspace instead of creating one.
 */
export const WaitingForAConnection = meta.story({
	args: {
		installations: [{ ...pending, waitsFor: "CONNECTION", joinsWorkspace: true }],
	},
	play: async ({ canvas }) => {
		canvas.getByText("Waiting for a connection");
		canvas.getByText("Already has a workspace");
		await expect(
			canvas.getByRole("button", { name: "Adopt the installation on octo-org" }),
		).toBeEnabled();
	},
});

/** The server refuses an adoption while the organization's workspace is being deleted, so only Decline is offered. */
export const WaitingForADeletion = meta.story({
	args: { installations: [{ ...pending, waitsFor: "DELETION" }] },
	play: async ({ canvas }) => {
		canvas.getByText("Waiting for a deletion");
		await expect(canvas.queryByRole("button", { name: /Adopt/u })).toBeNull();
		await expect(
			canvas.getByRole("button", { name: "Decline the installation on octo-org" }),
		).toBeEnabled();
	},
});

/** A decision on its way holds that installation's actions, and only those. */
export const Deciding = meta.story({
	args: { deciding: new Set([101]) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Adopt the installation on octo-org" }),
		).toBeDisabled();
		await expect(
			canvas.getByRole("button", { name: "Decline the installation on octo-org" }),
		).toBeDisabled();
		await expect(
			canvas.getByRole("button", { name: "Adopt the installation on mona" }),
		).toBeEnabled();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("table", { name: "GitHub installations", busy: true }),
		).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { installations: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No GitHub App installations yet")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /adopt|decline/iu })).toBeNull();
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});

/** A first read failed. Nothing is listed, and Retry asks again. */
export const LoadError = meta.story({
	args: {
		installations: [],
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		canvas.getByText("We could not load GitHub installations");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});

/** A failed refresh keeps the installations last read, with their actions, under the failure. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("These installations may be out of date");
		await expect(
			canvas.getByRole("button", { name: "Adopt the installation on octo-org" }),
		).toBeEnabled();
	},
});
