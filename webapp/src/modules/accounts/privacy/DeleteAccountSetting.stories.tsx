import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";
import { nextFrame } from "@/test/async";

import { DeleteAccountSetting } from "./DeleteAccountSetting";

const noSignInAsked = {
	open: false,
	onOpenChange: fn(),
	state: {
		status: "ready" as const,
		providers: [
			{
				registrationId: "github",
				providerType: "GITHUB",
				use: "SIGN_IN" as const,
				displayName: "GitHub",
			},
		],
	},
	onSignIn: fn(),
};

const meta = preview.meta({
	component: DeleteAccountSetting,
	parameters: { docs: isolatedDocs, layout: "padded" },
	args: {
		available: true,
		deleting: false,
		solelyOwned: { status: "ready", items: [] },
		onDelete: fn(),
		confirmation: noSignInAsked,
	},
});

/** Deletion waits for the exact confirmation phrase. */
export const ConfirmDeletion = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		// Deleting an account has no reverse, so page tools never see it (ADR 0170 decision 4).
		await expect(canvas.getByRole("button", { name: "Delete account" })).toHaveAttribute(
			"data-agent-hidden",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		const confirm = dialog.getByRole("button", { name: "Delete account" });
		await userEvent.click(dialog.getByLabelText("Confirmation phrase"));
		await userEvent.paste("delete my acc");
		await expect(confirm).toBeDisabled();
		await userEvent.type(dialog.getByLabelText("Confirmation phrase"), "ount");
		await userEvent.click(confirm);
		await expect(args.onDelete).toHaveBeenCalledOnce();
	},
});

/**
 * The reader is the only owner of an active and of a suspended workspace. The confirmation says what the
 * deletion leaves behind and links to the members who could take over, and it still deletes the account.
 */
export const DeleteAsTheOnlyOwner = meta.story({
	args: {
		solelyOwned: {
			status: "ready",
			items: [
				{ slug: "aet", name: "AET", membersOpen: true },
				{ slug: "spring-school", name: "Spring School", membersOpen: false },
			],
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expectSettledVisible(dialog.getByText("You are the only owner of 2 workspaces"));
		await expect(dialog.getByText(/nobody can delete them or change who owns them/u)).toBeVisible();
		await expect(dialog.getByRole("link", { name: "Members of AET" })).toHaveAttribute(
			"href",
			"/w/aet/admin/members",
		);
		// A suspended workspace opens no Members page.
		await expect(dialog.getByText("Spring School (suspended)")).toBeVisible();
		await expect(dialog.getAllByRole("link")).toHaveLength(1);
		await userEvent.click(dialog.getByLabelText("Confirmation phrase"));
		await userEvent.paste("delete my account");
		await userEvent.click(dialog.getByRole("button", { name: "Delete account" }));
		await expect(args.onDelete).toHaveBeenCalledOnce();
	},
});

/** The reader opened the confirmation before the workspaces are in. The check does not hold the deletion back. */
export const DeleteWhileCheckingOwnership = meta.story({
	args: {
		solelyOwned: { status: "loading" },
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expectSettledVisible(dialog.getByText("Checking which workspaces only you own…"));
		await userEvent.click(dialog.getByLabelText("Confirmation phrase"));
		await userEvent.paste("delete my account");
		await userEvent.click(dialog.getByRole("button", { name: "Delete account" }));
		await expect(args.onDelete).toHaveBeenCalledOnce();
	},
});

const retryOwnershipCheck = fn();

/** The workspaces could not be read, so the confirmation says that it cannot name them. */
export const DeleteWhenTheOwnershipCheckFailed = meta.story({
	args: {
		solelyOwned: {
			status: "error",
			error: new Error("Failed to fetch"),
			onRetry: retryOwnershipCheck,
			pending: false,
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expectSettledVisible(
			dialog.getByText("We could not check which workspaces only you own"),
		);
		// The region waits in the page, so the notice after a successful retry is announced.
		await expect(dialog.getByRole("status")).toBeEmptyDOMElement();
		await userEvent.click(dialog.getByRole("button", { name: "Retry" }));
		await expect(retryOwnershipCheck).toHaveBeenCalledOnce();
		await userEvent.click(dialog.getByLabelText("Confirmation phrase"));
		await userEvent.paste("delete my account");
		await userEvent.click(dialog.getByRole("button", { name: "Delete account" }));
		await expect(args.onDelete).toHaveBeenCalledOnce();
	},
});

/**
 * Deleting from the keyboard. The confirmation keeps the reader's focus while the deletion runs: the
 * action is pending, not disabled.
 */
export const DeleteByKeyboard = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(deleting, setDeleting) => (
				<DeleteAccountSetting
					{...args}
					deleting={deleting}
					onDelete={() => {
						args.onDelete();
						setDeleting(true);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas, userEvent }) => {
		canvas.getByRole("button", { name: "Delete account" }).focus();
		await userEvent.keyboard("{Enter}");
		const dialog = await screen.findByRole("alertdialog", { name: "Delete your account?" });
		// The dialog opens on its safe choice; the phrase comes before it.
		await waitFor(async () =>
			expect(within(dialog).getByRole("button", { name: "Cancel" })).toHaveFocus(),
		);
		await userEvent.tab({ shift: true });
		await expect(within(dialog).getByLabelText("Confirmation phrase")).toHaveFocus();
		await userEvent.keyboard("delete my account");
		await userEvent.tab();
		await userEvent.tab();
		const confirm = within(dialog).getByRole("button", { name: "Delete account" });
		await expect(confirm).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onDelete).toHaveBeenCalledOnce();
		// Chrome moves focus off a button that turned disabled a frame later, so the check waits for it.
		await nextFrame();
		await nextFrame();
		await expect(within(dialog).getByRole("button", { name: "Deleting…" })).toHaveFocus();
	},
});

/** Pending, not disabled: the button stays focusable and starts nothing. */
export const Deleting = meta.story({
	args: {
		deleting: true,
	},
	play: async ({ canvas }) => {
		const deleting = canvas.getByRole("button", { name: "Deleting…" });
		await expect(deleting).toHaveAttribute("aria-disabled", "true");
		deleting.focus();
		await expect(deleting).toHaveFocus();
	},
});

/** The signed-in account is not known yet, so the server could not confirm whose account to delete. */
export const DeletionUnavailable = meta.story({
	args: {
		available: false,
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByLabelText("Confirmation phrase"));
		await userEvent.paste("delete my account");
		await expect(dialog.getByRole("button", { name: "Delete account" })).toBeDisabled();
	},
});

/** The server asked for a recent sign-in before it deletes the account. */
export const AsksForARecentSignIn = meta.story({
	args: {
		confirmation: { ...noSignInAsked, open: true, maxAgeSeconds: 300 },
	},
	play: async () => {
		const dialog = await screen.findByRole("dialog", { name: "Confirm access" });
		await expectSettledVisible(
			within(dialog).getByRole("button", { name: "Continue with GitHub" }),
		);
	},
});

export const Suspended = meta.story({
	args: { solelyOwned: { status: "suspended" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		await expect(await screen.findByText(/you cannot transfer your workspaces/u)).toBeVisible();
	},
});
