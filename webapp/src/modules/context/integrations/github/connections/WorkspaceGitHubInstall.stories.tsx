import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";

import { WorkspaceGitHubInstall } from "./WorkspaceGitHubInstall";

const onOpenChange = fn();

const meta = preview.meta({
	component: WorkspaceGitHubInstall,
	render: renderDialog(WorkspaceGitHubInstall),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		onOpenChange,
		title: "Add organization",
		workspaceName: "Harbor",
		setup: { status: "ready" },
		available: true,
		pending: false,
		onInstall: fn(),
	},
});

async function dialog() {
	const panel = await screen.findByRole("dialog", { name: "Add organization" });
	await expectSettledVisible(panel);
	return within(panel);
}

/** The sentence names the workspace by its name, and Escape closes the dialog. */
export const Default = meta.story({
	play: async ({ args }) => {
		const panel = await dialog();
		await expect(panel.getByText("Harbor")).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Continue to GitHub" }));
		await expect(args.onInstall).toHaveBeenCalledOnce();
		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		// UI SDK also passes the details of the request.
		await expect(onOpenChange.mock.lastCall?.[0]).toBe(false);
	},
});

export const Opening = meta.story({
	args: { pending: true },
	play: async () => {
		const panel = await dialog();
		await expect(panel.getByRole("button", { name: "Opening GitHub…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Loading = meta.story({
	args: { setup: { status: "loading" } },
	play: async () => {
		const panel = await dialog();
		await expect(panel.queryByRole("button", { name: "Continue to GitHub" })).toBeNull();
	},
});

/** The workspace can add no account, for example because the offer was withdrawn after the list loaded. */
export const Refused = meta.story({
	args: { available: false },
	play: async () => {
		const panel = await dialog();
		await expect(panel.getByText("Connection unavailable")).toBeVisible();
		await expect(panel.queryByRole("button", { name: "Continue to GitHub" })).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		setup: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
	play: async ({ args }) => {
		const panel = await dialog();
		await expect(panel.getByText("Couldn’t load GitHub setup")).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: /retry/iu }));
		await expect(args.setup.status === "error" && args.setup.onRetry).toHaveBeenCalledOnce();
	},
});
