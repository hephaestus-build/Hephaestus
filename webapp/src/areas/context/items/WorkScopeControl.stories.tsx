import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkScopeControl } from "./WorkScopeControl";

const meta = preview.meta({
	component: WorkScopeControl,
	parameters: { layout: "padded" },
	args: { scope: "yours", onScopeChange: fn() },
});

/** Your own work is open. The other scope is one press away. */
export const Yours = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const group = canvas.getByRole("radiogroup", { name: "Whose work" });
		await expect(canvas.getByRole("radio", { name: "Yours" })).toBeChecked();
		await expect(group).toHaveTextContent("YoursWorkspace");
		await userEvent.click(canvas.getByRole("radio", { name: "Workspace" }));
		await expect(args.onScopeChange).toHaveBeenLastCalledWith("workspace");
	},
});

/** The work of everybody in the workspace is open. */
export const Workspace = meta.story({
	args: { scope: "workspace" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("radio", { name: "Workspace" })).toBeChecked();
		canvas.getByRole("radio", { name: "Workspace" }).focus();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(args.onScopeChange).toHaveBeenLastCalledWith("yours");
	},
});

/** At 320 CSS pixels the two choices stay on one line. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const yours = canvas.getByRole("radio", { name: "Yours" }).getBoundingClientRect();
		const workspace = canvas.getByRole("radio", { name: "Workspace" }).getBoundingClientRect();
		await expect(yours.top).toBe(workspace.top);
	},
});
