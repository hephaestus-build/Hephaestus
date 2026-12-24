import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceGitHubReconnect } from "./WorkspaceGitHubReconnect";

const meta = preview.meta({
	component: WorkspaceGitHubReconnect,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { account: "acme", onReconnect: fn(), pending: false },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/on the GitHub account acme again/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Reconnect GitHub" }));
		await expect(args.onReconnect).toHaveBeenCalledOnce();
	},
});

export const Opening = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Opening GitHub…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Without a GitHub App on this instance, there is nothing to press. The card names who can help. */
export const NotSetUp = meta.story({
	args: { onReconnect: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/ask your instance operator/iu)).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});
