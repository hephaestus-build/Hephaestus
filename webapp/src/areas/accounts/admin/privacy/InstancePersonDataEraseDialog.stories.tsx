import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import { InstancePersonDataEraseDialog } from "./InstancePersonDataEraseDialog";

const meta = preview.meta({
	component: InstancePersonDataEraseDialog,
	render: renderDialog(InstancePersonDataEraseDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		resume: false,
		names: ["Ada Lovelace", "ada (GitLab · https://gitlab.example.com)"].map((name) => ({
			key: name,
			content: name,
		})),
		externalDeliveryCount: 0,
		onOpenChange: fn(),
		onConfirm: fn(),
	},
});

/** The admin sees whose data goes before they confirm. */
export const KnownPerson = meta.story({
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		const person = within(dialog.getByRole("region", { name: "Person" }));
		await waitFor(async () => expect(person.getByText("Ada Lovelace")).toBeVisible());
		await expect(person.getByText("ada (GitLab · https://gitlab.example.com)")).toBeVisible();
	},
});

/** Hephaestus knows only the IDs, so the admin compares them with the request. */
export const UnknownPerson = meta.story({
	args: { names: [] },
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await waitFor(async () =>
			expect(dialog.getByText(/knows no name and no login of this person/u)).toBeVisible(),
		);
		await expect(dialog.queryByRole("region", { name: "Person" })).toBeNull();
	},
});

/** The phrase is case-sensitive; spaces around it are ignored. */
export const EnterToConfirm = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await waitFor(async () =>
			expect(dialog.getByText(/the data of this person in every store/u)).toBeVisible(),
		);
		await expect(dialog.getByText(/other people also lose the answers/iu)).toBeVisible();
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
		await expect(
			dialog.getByText("Choose what happened to the listed copies.", { selector: "[role=alert]" }),
		).toBeVisible();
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
