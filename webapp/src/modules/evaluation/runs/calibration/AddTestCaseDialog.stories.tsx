import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { AddTestCaseDialog } from "./AddTestCaseDialog";

const meta = preview.meta({
	component: AddTestCaseDialog,
	args: {
		open: true,
		onOpenChange: fn(),
		practices: [
			{ value: "51", label: "Describe what and why" },
			{ value: "62", label: "Test the change" },
		],
		onAdd: fn(),
	},
});

export const Default = meta.story({
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Add test case" }));
		await expect(dialog.getByText("Enter the link to the work.")).toBeVisible();
		await expect(dialog.getByText("Choose a practice.")).toBeVisible();
		await expect(args.onAdd).not.toHaveBeenCalled();
	},
});

/** A workflow with one practice needs no choice. */
export const OnePractice = meta.story({
	args: { practices: [{ value: "51", label: "Describe what and why" }] },
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.type(
			dialog.getByRole("textbox", { name: "Link to the work" }),
			"https://github.com/acme/orbit/pull/412",
		);
		await userEvent.click(dialog.getByRole("button", { name: "Add test case" }));
		await expect(args.onAdd).toHaveBeenCalledWith({
			url: "https://github.com/acme/orbit/pull/412",
			practice: "51",
		});
	},
});

export const Saving = meta.story({ args: { pending: true } });

export const ErrorState = meta.story({
	name: "Error",
	args: { error: "We could not find this work, or you cannot open it." },
});

export const LiveItem = meta.story({
	args: { live: true, practices: [{ value: "51", label: "Describe what and why" }] },
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		const url = "https://github.com/acme/app/pull/42";
		await userEvent.type(dialog.getByRole("textbox"), url);
		await userEvent.click(dialog.getByRole("button", { name: "Estimate cost" }));
		await expect(args.onAdd).toHaveBeenCalledWith({ url, practice: "51" });
	},
});
export const Estimating = meta.story({ args: { live: true, pending: true } });
export const EstimateFailed = meta.story({
	args: { live: true, error: "Check the link and your access to this work." },
});
