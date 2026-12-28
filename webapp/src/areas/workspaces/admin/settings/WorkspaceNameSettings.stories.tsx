import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceNameSettings } from "./WorkspaceNameSettings";

const meta = preview.meta({
	component: WorkspaceNameSettings,
	args: { displayName: "Software Engineering", pending: false, onSave: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const input = canvas.getByRole("textbox", { name: "Workspace name" });
		await userEvent.clear(input);
		await userEvent.type(input, "Software Engineering Lab");
		await userEvent.click(canvas.getByRole("button", { name: "Save name" }));
		await expect(args.onSave).toHaveBeenCalledWith("Software Engineering Lab");
	},
});

export const Saving = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Workspace name" })).toHaveAttribute(
			"readonly",
		);
	},
});

export const SaveFailed = meta.story({
	args: { error: new Error("Connection unavailable") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not save the workspace name")).toBeVisible();
	},
});
