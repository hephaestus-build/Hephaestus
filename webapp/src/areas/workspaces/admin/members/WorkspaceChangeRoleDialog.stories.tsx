import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { expectSettledVisible } from "@/stories/overlay";

import type { WorkspaceRoleChange } from "./workspace-members";
import { WorkspaceChangeRoleDialog } from "./WorkspaceChangeRoleDialog";

const makeOwner: WorkspaceRoleChange = {
	accountId: "11",
	name: "Ada Lovelace",
	from: "ADMIN",
	to: "OWNER",
	own: false,
	rejoins: false,
};
const ownDemotion: WorkspaceRoleChange = {
	accountId: "42",
	name: "The Octocat",
	from: "ADMIN",
	to: "MEMBER",
	own: true,
	rejoins: false,
};

/**
 * Asks before a workspace role change that is hard to take back. Other role changes save in one
 * step and never open it.
 */
const meta = preview.meta({
	component: WorkspaceChangeRoleDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<WorkspaceChangeRoleDialog {...args} change={open ? args.change : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: { change: makeOwner, onConfirm: fn(), onClose: fn() },
});

/** Making someone an owner: the reader learns that the new owner can delete the workspace. */
export const MakeOwner = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", { name: "Make Ada Lovelace an owner?" });
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveAccessibleDescription(
			"Ada Lovelace will be able to delete this workspace and change anyone’s role, including yours.",
		);
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

/** Adding back a member who left as an owner asks first, as making an owner does. */
export const AddBackFormerOwner = meta.story({
	args: { change: { ...makeOwner, from: "OWNER", rejoins: true } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Add Ada Lovelace back as an owner?",
		});
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveAccessibleDescription(
			/^Ada Lovelace will be able to delete this workspace/u,
		);
		await expect(within(dialog).getByRole("button", { name: "Add back as owner" })).toBeEnabled();
	},
});

/** Confirming hands the change back and closes at once; the row reports the outcome. */
export const ConfirmCommitsAndCloses = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Make owner" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(makeOwner);
		await expect(args.onClose).toHaveBeenCalledTimes(1);
	},
});

/** Lowering your own role deletes nothing, so its confirm uses the default style, not the destructive one. */
export const RemoveOwnAdminAccess = meta.story({
	args: { change: ownDemotion },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Remove your admin access?" });
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveAccessibleDescription(
			"You become a member and can no longer manage this workspace. An admin or owner can give you admin access again.",
		);
		await expect(within(dialog).getByRole("button", { name: "Remove admin access" })).toBeEnabled();
	},
});

/** Cancel commits nothing. */
export const CancelCommitsNothing = meta.story({
	args: { change: ownDemotion },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Cancel" }));
		await expect(args.onClose).toHaveBeenCalled();
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

/** An owner who becomes an admin keeps admin access, so the dialog names only what they lose. */
export const GiveUpOwnOwnerRole = meta.story({
	args: { change: { ...ownDemotion, from: "OWNER", to: "ADMIN" } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Give up your owner role?" });
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveAccessibleDescription(/^You stay an admin/u);
		await expect(within(dialog).getByRole("button", { name: "Give up owner role" })).toBeEnabled();
	},
});

/** Unmaking another owner asks first, as making one does: only an owner can undo it. */
export const RemoveAnotherOwner = meta.story({
	args: { change: { ...makeOwner, from: "OWNER", to: "ADMIN" } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Remove Ada Lovelace’s owner role?",
		});
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveAccessibleDescription(
			/Only an owner can make them an owner again\.$/u,
		);
		await expect(within(dialog).getByRole("button", { name: "Remove owner role" })).toBeEnabled();
	},
});

/** An owner who becomes a member is told that only an owner can restore the owner role. */
export const OwnerBecomesMember = meta.story({
	args: { change: { ...ownDemotion, from: "OWNER" } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Remove your admin access?" });
		await expect(dialog).toHaveAccessibleDescription(
			/Only an owner can make you an owner again\.$/u,
		);
	},
});
