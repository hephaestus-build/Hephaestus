import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { InstancePersonDataEraseDialog } from "./InstancePersonDataEraseDialog";

const meta = preview.meta({
	component: InstancePersonDataEraseDialog,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		open: true,
		resume: false,
		rowCount: 14,
		storeCount: 5,
		externalDeliveryCount: 0,
		onOpenChange: fn(),
		onConfirm: fn(),
	},
});

/** The phrase is case-sensitive; spaces around it are ignored. */
export const EnterToConfirm = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await waitFor(async () => expect(dialog.getByText(/14 rows in 5 stores/u)).toBeVisible());
		const phrase = dialog.getByLabelText("Enter ERASE to confirm");
		const submit = dialog.getByRole("button", { name: "Erase data" });

		await userEvent.type(phrase, "erase");
		await userEvent.click(submit);
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await waitFor(async () => expect(phrase).toHaveAccessibleDescription("Enter ERASE exactly."));

		await userEvent.clear(phrase);
		await userEvent.type(phrase, " ERASE ");
		await userEvent.click(submit);
		await expect(args.onConfirm).toHaveBeenCalledWith("none");
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
		await expect(dialog.queryByRole("radiogroup")).toBeNull();
	},
});

/** Listed copies outside Hephaestus need one of two answers before the erasure starts. */
export const ListedCopiesNeedAChoice = meta.story({
	args: { externalDeliveryCount: 2 },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		const choice = dialog.getByRole("radiogroup", { name: "What happened to the listed copies?" });
		await expect(choice).toHaveAccessibleDescription(
			"Erasure does not remove copies outside Hephaestus. Remove each one first.",
		);
		await userEvent.type(dialog.getByLabelText(/to confirm/iu), "ERASE");
		await userEvent.click(dialog.getByRole("button", { name: "Erase data" }));
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await waitFor(async () =>
			expect(choice).toHaveAccessibleDescription(
				"Erasure does not remove copies outside Hephaestus. Remove each one first. Choose what happened to the listed copies.",
			),
		);
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

export const AllListedCopiesRemoved = meta.story({
	args: { externalDeliveryCount: 2 },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("radio", { name: "I removed all 2 listed copies" }));
		await userEvent.type(dialog.getByLabelText(/to confirm/iu), "ERASE");
		await userEvent.click(dialog.getByRole("button", { name: "Erase data" }));
		await expect(args.onConfirm).toHaveBeenCalledWith("removed");
	},
});

/** The administrator could not find a copy; the erasure finishes and records that it may still exist. */
export const ACopyNotConfirmedGone = meta.story({
	args: { externalDeliveryCount: 1 },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByRole("radio", { name: "I removed the listed copy" })).toBeVisible();
		const unconfirmed = dialog.getByRole("radio", {
			name: "I could not confirm that every copy is gone",
		});
		await expect(unconfirmed).toHaveAccessibleDescription(/records that a copy may still exist/u);
		await userEvent.click(unconfirmed);
		await userEvent.type(dialog.getByLabelText(/to confirm/iu), "ERASE");
		await userEvent.click(dialog.getByRole("button", { name: "Erase data" }));
		await expect(args.onConfirm).toHaveBeenCalledWith("unconfirmed");
	},
});

export const Resume = meta.story({
	args: { resume: true },
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await waitFor(async () =>
			expect(dialog.getByRole("heading", { name: "Resume erasure?" })).toBeVisible(),
		);
		await expect(dialog.getByRole("button", { name: "Resume erasure" })).toBeEnabled();
	},
});

/** An account deletion stopped for a listed copy resumes with the same choice. */
export const ResumeWithListedCopies = meta.story({
	args: { resume: true, externalDeliveryCount: 1 },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(
			dialog.getByRole("radio", { name: "I could not confirm that every copy is gone" }),
		);
		await userEvent.type(dialog.getByLabelText(/to confirm/iu), "ERASE");
		await userEvent.click(dialog.getByRole("button", { name: "Resume erasure" }));
		await expect(args.onConfirm).toHaveBeenCalledWith("unconfirmed");
	},
});
