import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { IncludeFilesDialog } from "./IncludeFilesDialog";

const LINK = "https://www.figma.com/design/Qm3xLp0aVtR8sKd2WzYb1N/Payment?node-id=6-7";
const checked = {
	status: "checked",
	scope: "file:Qm3xLp0aVtR8sKd2WzYb1N",
	name: "Payment",
	files: 1,
} as const;

async function openDialog() {
	const dialog = await screen.findByRole("dialog", { name: "Include files" });
	await expectSettledVisible(dialog);
	return within(dialog);
}

/** The step that includes one Figma file or folder. `FileSelection` has the states of its form. */
const meta = preview.meta({
	component: IncludeFilesDialog,
	args: {
		open: true,
		onOpenChange: fn(),
		check: { status: "idle" },
		onCheck: fn(),
		onChange: fn(),
		onInclude: fn(),
	},
});

export const Open = meta.story({
	play: async ({ args, userEvent }) => {
		const dialog = await openDialog();
		await expect(dialog.getByLabelText("Figma link or folder ID")).toHaveFocus();
		await userEvent.keyboard("{Escape}");
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
	},
});

/** Figma answered: the admin chooses who can see the file before it is included. */
export const Checked = meta.story({
	args: { check: checked },
	play: async ({ args, userEvent }) => {
		const dialog = await openDialog();
		await userEvent.type(dialog.getByLabelText("Figma link or folder ID"), LINK);
		await expect(dialog.getByText("Payment · 1 file")).toBeVisible();
		await userEvent.click(dialog.getByRole("radio", { name: /Only members/u }));
		await userEvent.click(dialog.getByRole("button", { name: "Include file" }));
		await expect(args.onInclude).toHaveBeenCalledWith(checked.scope, false);
	},
});

/** While the server stores the choice, the dialog stays: Escape does not close it. */
export const Saving = meta.story({
	args: { check: { ...checked, pending: true } },
	play: async ({ args, userEvent }) => {
		const dialog = await openDialog();
		await expect(dialog.queryByRole("button", { name: "Close" })).toBeNull();
		await userEvent.keyboard("{Escape}");
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

/** The whole choice fits a phone, and the form scrolls inside the dialog when it does not. */
export const OnAPhone = meta.story({
	args: { check: checked },
	globals: { viewport: { value: "reflow" } },
	play: async ({ userEvent }) => {
		const dialog = await openDialog();
		await userEvent.type(dialog.getByLabelText("Figma link or folder ID"), LINK);
		await expect(dialog.getByRole("button", { name: "Include file" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
