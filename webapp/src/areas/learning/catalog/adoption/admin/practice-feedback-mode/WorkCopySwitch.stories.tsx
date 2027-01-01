import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { WorkCopySwitch } from "./WorkCopySwitch";

const meta = preview.meta({
	component: WorkCopySwitch,
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	args: {
		label: "Post on the work for Testing",
		confirm:
			"Lets Hephaestus post a copy of its feedback on the work for the practices in Testing.",
		checked: true,
		onChange: fn(),
	},
});

export const On = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Post on the work for Testing" });
		await expect(control).toBeChecked();
		await userEvent.click(control);
		await expect(args.onChange).toHaveBeenCalledWith(false);
		// The switch shows the saved choice. Only a saved change moves it.
		await expect(control).toBeChecked();
		await expectNoPageOverflow();
	},
});

export const Off = meta.story({
	args: { checked: false },
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Post on the work for Testing" });
		await expect(control).not.toBeChecked();
		await userEvent.click(control);
		await expect(args.onChange).toHaveBeenCalledWith(true);
	},
});

/** On a scope that follows an inherited mode, the switch also saves that mode as the scope's own. */
export const AlsoSetsTheMode = meta.story({
	args: {
		alsoSets: "This also sets Testing to Automatic, so it stops following the workspace default.",
	},
	play: async ({ canvas }) => {
		const control = canvas.getByRole("switch", { name: "Post on the work for Testing" });
		await expect(control).toHaveAccessibleDescription(
			"This also sets Testing to Automatic, so it stops following the workspace default.",
		);
		await expect(control).toHaveAttribute(
			"data-agent-confirm",
			expect.stringContaining("This also sets"),
		);
	},
});

export const OffForTheWorkspace = meta.story({
	args: { checked: true, lockedBecause: "Off for the workspace. Turn it on there first." },
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Post on the work for Testing" });
		await expect(control).not.toBeChecked();
		await expect(control).toBeDisabled();
		await expect(control).toHaveAccessibleDescription(
			"Off for the workspace. Turn it on there first.",
		);
		await userEvent.click(control);
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

/** A change is in flight. The switch stays in the tab order and shows the saved choice. */
export const Saving = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		const control = canvas.getByRole("switch", { name: "Post on the work for Testing" });
		await expect(control).toBeChecked();
		await expect(control).not.toBeDisabled();
	},
});

/** A save that fails leaves the saved choice. The toast reports the failure. */
export const SaveRefused = meta.story({
	args: { checked: false },
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Post on the work for Testing" });
		await userEvent.click(control);
		await expect(args.onChange).toHaveBeenCalledWith(true);
		await expect(control).not.toBeChecked();
	},
});
