import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceInvitation } from "@/modules/organizations/workspaces/join/WorkspaceInvitation";

const ready = { status: "ready", replace: fn(), revoke: fn() } as const;

/**
 * The link that lets people join a workspace. People shows it, and so does the last step of
 * creating a workspace.
 */
const meta = preview.meta({
	component: WorkspaceInvitation,
	args: { invitation: ready },
	parameters: { layout: "padded" },
});

/** No link exists yet: one action creates it. */
export const NoLink = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Copy link" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Create invitation link" }));
		await expect(ready.replace).toHaveBeenCalledOnce();
	},
});

const copy = fn();

/** A link exists: copy it, replace it, or revoke it. The last two end the link for everyone, so they ask first. */
export const WithLink = meta.story({
	args: { invitation: { ...ready, copy } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Copy link" }));
		await expect(copy).toHaveBeenCalledOnce();

		const revoke = canvas.getByRole("button", { name: "Revoke link" });
		await userEvent.click(revoke);
		const question = await screen.findByRole("alertdialog", {
			name: "Revoke the invitation link?",
		});
		await userEvent.click(within(question).getByRole("button", { name: "Cancel" }));
		await waitFor(async () => expect(revoke).toHaveFocus());
		await expect(ready.revoke).not.toHaveBeenCalled();

		await userEvent.click(canvas.getByRole("button", { name: "Replace link" }));
		const replacement = await screen.findByRole("alertdialog", {
			name: "Replace the invitation link?",
		});
		await userEvent.click(within(replacement).getByRole("button", { name: "Replace link" }));
		await expect(ready.replace).toHaveBeenCalledOnce();
	},
});

/** The link is being revoked. No second change starts, and the button keeps the focus. */
export const Revoking = meta.story({
	args: { invitation: { ...ready, copy, pending: "revoke" } },
	play: async ({ canvas }) => {
		const revoke = canvas.getByRole("button", { name: "Revoking…" });
		revoke.focus();
		await expect(revoke).toHaveFocus();
		await expect(canvas.getByRole("button", { name: "Copy link" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Replace link" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The first link is being created. */
export const Creating = meta.story({
	args: { invitation: { ...ready, pending: "replace" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Creating…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Loading = meta.story({
	args: { invitation: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Loading invitation…");
	},
});

const retry = fn();

export const LoadFailed = meta.story({
	args: { invitation: { status: "error", retry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
