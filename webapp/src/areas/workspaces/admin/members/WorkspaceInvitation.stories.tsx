import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceInvitation } from "./WorkspaceInvitation";

const ready = { status: "ready", pending: false, replace: fn(), revoke: fn() } as const;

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

/** A link exists: copy it, replace it, or revoke it. */
export const WithLink = meta.story({
	args: { invitation: { ...ready, copy } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Copy link" }));
		await expect(copy).toHaveBeenCalledOnce();
		await expect(canvas.getByRole("button", { name: "Replace link" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Revoke link" })).toBeEnabled();
	},
});

/** A change is on its way, so no second one starts. */
export const Changing = meta.story({
	args: { invitation: { ...ready, copy, pending: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Copy link" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Replace link" })).toBeDisabled();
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
		await userEvent.click(canvas.getByRole("button", { name: "Retry invitation" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
