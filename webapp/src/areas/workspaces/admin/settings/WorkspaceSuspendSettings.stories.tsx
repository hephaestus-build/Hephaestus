import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceSuspendSettings } from "./WorkspaceSuspendSettings";

const meta = preview.meta({
	component: WorkspaceSuspendSettings,
	args: { workspaceName: "Software Engineering", pending: false, onSuspend: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Suspend workspace" }));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Suspend Software Engineering?",
		});
		await userEvent.click(within(dialog).getByRole("button", { name: "Suspend workspace" }));
		await expect(args.onSuspend).toHaveBeenCalledOnce();
	},
});

export const Suspending = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Suspending…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const SuspendFailed = meta.story({
	args: { error: new Error("Connection unavailable") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not suspend the workspace")).toBeVisible();
	},
});
