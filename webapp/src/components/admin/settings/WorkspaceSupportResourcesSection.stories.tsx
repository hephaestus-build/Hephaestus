import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceSupportResourcesSection } from "./WorkspaceSupportResourcesSection";

const meta = preview.meta({
	component: WorkspaceSupportResourcesSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: {
			status: "saved",
			text: "Ask the trusted contact of the team: https://example.org/team",
			removing: false,
		},
		onRemove: fn(),
		removedFocusId: "workspace-settings-heading",
	},
});

/** The saved text, which an admin can remove after a confirmation. */
export const SavedText = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/Ask the trusted contact of the team/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Remove text" }));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Remove the support resources of this workspace?",
		});
		await expect(args.onRemove).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Remove text" }));
		await expect(args.onRemove).toHaveBeenCalledOnce();
	},
});

export const Removing = meta.story({
	args: { state: { status: "saved", text: "Ask the trusted contact.", removing: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Removing…" })).toBeVisible();
	},
});

/** The read failed, so the section does not claim that the workspace has no text. */
export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Retry/u })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Remove text" })).not.toBeInTheDocument();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
});
