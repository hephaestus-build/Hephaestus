import { ShieldCheck, ShieldOff } from "lucide-react";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import type { AdminAccountView } from "@/api/types.gen";

import { ChangeRoleDialog } from "./ChangeRoleDialog";

const regularUser: AdminAccountView = {
	id: 2,
	displayName: "Bob User",
	primaryEmail: "bob@example.com",
	appRole: "USER",
	organizationAdmin: false,
	status: "ACTIVE",
};
const adminUser: AdminAccountView = {
	...regularUser,
	id: 3,
	displayName: "Ada Admin",
	appRole: "APP_ADMIN",
};

/**
 * Confirms toggling a single account between User and Instance admin. Granting is an elevation, so it is
 * surfaced as a destructive-styled confirmation; revoking is neutral.
 */
const meta = preview.meta({
	component: ChangeRoleDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<ChangeRoleDialog {...args} user={open ? args.user : null} onOpenChange={onOpenChange} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: { onOpenChange: fn(), onConfirm: fn(), pending: false },
});

/** Granting Instance admin — destructive-styled "Grant instance admin" action; confirming reports the next role. */
export const GrantAdmin = meta.story({
	args: { user: regularUser, icon: ShieldCheck },
	play: async ({ args }) => {
		await screen.findByRole("alertdialog");
		screen.getByText("Grant instance admin?");
		await expect(screen.getByRole("alertdialog")).toHaveTextContent(
			/gets the Instance admin role/u,
		);
		await userEvent.click(screen.getByRole("button", { name: "Grant instance admin" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(regularUser, "APP_ADMIN");
	},
});

/** Revoking Instance admin — neutral confirmation; confirming downgrades to USER. */
export const RevokeAdmin = meta.story({
	args: { user: adminUser, icon: ShieldOff },
	play: async ({ args }) => {
		await screen.findByRole("alertdialog");
		await userEvent.click(screen.getByRole("button", { name: "Revoke instance admin" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(adminUser, "USER");
	},
});

/** In flight: the confirm action blocks a double-submit, and Cancel still lets the reader leave (ADR 0027). */
export const Pending = meta.story({
	args: { user: regularUser, icon: ShieldCheck, pending: true },
	play: async ({ args }) => {
		await screen.findByRole("alertdialog");
		await expect(screen.getByRole("button", { name: /grant instance admin/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.click(screen.getByRole("button", { name: "Cancel" }));
		await expect(args.onOpenChange).toHaveBeenCalledWith(false, expect.anything());
	},
});

/** The server refused: the reason stays in the open dialog. */
export const Refused = meta.story({
	args: {
		user: adminUser,
		icon: ShieldOff,
		errorMessage: "At least one instance admin must remain.",
	},
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByRole("alert")).toHaveTextContent(
			"At least one instance admin must remain.",
		);
	},
});

/** Restored accounts can have only an ID until the next sign-in. */
export const NoName = meta.story({
	args: { user: { ...regularUser, displayName: "", primaryEmail: undefined }, icon: ShieldCheck },
	play: async () => {
		await expect(await screen.findByRole("alertdialog")).toHaveTextContent(
			"account 2 gets the Instance admin role",
		);
	},
});
