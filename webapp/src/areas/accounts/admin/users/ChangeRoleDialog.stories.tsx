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
 * The scope stays visible while the admin confirms a change.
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

/** Granting Instance admin — destructive-styled "Grant instance admin" action. */
export const GrantAdmin = meta.story({
	args: { user: regularUser, scope: "instance" },
	play: async ({ args }) => {
		await screen.findByRole("alertdialog");
		screen.getByText("Grant instance admin?");
		await expect(screen.getByRole("alertdialog")).toHaveTextContent(
			/gets the Instance admin role/u,
		);
		await userEvent.click(screen.getByRole("button", { name: "Grant instance admin" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});

/** Revoking Instance admin — neutral confirmation. */
export const RevokeAdmin = meta.story({
	args: { user: adminUser, scope: "instance" },
	play: async ({ args }) => {
		await screen.findByRole("alertdialog");
		await userEvent.click(screen.getByRole("button", { name: "Revoke instance admin" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});

/** In flight: the confirm action blocks a double-submit, and Cancel still lets the reader leave (ADR 0027). */
export const Pending = meta.story({
	args: { user: regularUser, scope: "instance", pending: true },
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
		scope: "instance",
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
	args: { user: { ...regularUser, displayName: "", primaryEmail: undefined }, scope: "instance" },
	play: async () => {
		await expect(await screen.findByRole("alertdialog")).toHaveTextContent(
			"account 2 gets the Instance admin role",
		);
	},
});

export const GrantOrganizationAdmin = meta.story({
	args: { user: regularUser, scope: "organization" },
	play: async ({ args }) => {
		const dialog = within(
			await screen.findByRole("alertdialog", { name: "Grant organization admin?" }),
		);
		dialog.getByText(/can manage people/u);
		await userEvent.click(dialog.getByRole("button", { name: "Grant organization admin" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});

export const RevokeOrganizationAdmin = meta.story({
	args: { user: { ...adminUser, organizationAdmin: true }, scope: "organization" },
	play: async ({ args }) => {
		const dialog = within(
			await screen.findByRole("alertdialog", { name: "Revoke organization admin?" }),
		);
		dialog.getByText(/must sign in again/u);
		await userEvent.click(dialog.getByRole("button", { name: "Revoke organization admin" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});
