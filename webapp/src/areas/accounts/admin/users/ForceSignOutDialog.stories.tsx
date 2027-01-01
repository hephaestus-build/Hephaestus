import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import type { AdminAccountView } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed } from "@/stories/overlay";

import { ForceSignOutDialog } from "./ForceSignOutDialog";

const ada: AdminAccountView = {
	id: 2,
	displayName: "Ada Lovelace",
	primaryEmail: "ada@example.com",
	appRole: "USER",
	organizationAdmin: false,
	status: "ACTIVE",
};

/** Confirms ending every session of an account in the instance users table. */
const meta = preview.meta({
	component: ForceSignOutDialog,
	render: renderDialog(ForceSignOutDialog),
	parameters: { docs: isolatedDocs },
	args: { user: ada, open: true, pending: false, onOpenChange: fn(), onConfirm: fn() },
});

export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", { name: "Force sign out Ada Lovelace?" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Force sign out" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});

/** While the sign-out runs, the action says so. It stays focusable and starts nothing. */
export const SigningOut = meta.story({
	args: { pending: true },
	play: async ({ args }) => {
		const signingOut = await screen.findByRole("button", { name: "Signing out…" });
		await expect(signingOut).toHaveAttribute("aria-disabled", "true");
		signingOut.focus();
		await expect(signingOut).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

/** The email identifies the account when the display name is missing. */
export const NoName = meta.story({
	args: { user: { ...ada, displayName: "" } },
	play: async () => {
		await screen.findByRole("alertdialog", { name: "Force sign out ada@example.com?" });
	},
});

/** The page's part: a row's action opens the dialog, and it closes once the sessions end. */
function SignOutThatCloses({ onConfirm }: { onConfirm: () => void }) {
	const [state, setState] = useState({ open: false, pending: false });
	return (
		<>
			<Button variant="outline" onClick={() => setState({ open: true, pending: false })}>
				Force sign out Ada Lovelace…
			</Button>
			<ForceSignOutDialog
				user={ada}
				open={state.open}
				pending={state.pending}
				onOpenChange={(open) => setState((current) => ({ ...current, open }))}
				onConfirm={() => {
					onConfirm();
					setState({ open: true, pending: true });
					void standInRequest().then(() => {
						setState({ open: false, pending: false });
					});
				}}
			/>
		</>
	);
}

/**
 * Signing out from the keyboard. Escape closes only the confirmation and returns focus to the control
 * that opened it. A confirmed sign-out keeps focus on the action while it runs, and focus returns to
 * that control when the dialog closes.
 */
export const SignOutByKeyboard = meta.story({
	args: { open: false },
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => <SignOutThatCloses onConfirm={args.onConfirm} />,
	play: async ({ args, canvas }) => {
		const opener = canvas.getByRole("button", { name: "Force sign out Ada Lovelace…" });
		const dialog = await openConfirmByKeyboard(opener, "Force sign out Ada Lovelace?");
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Force sign out" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expectPendingKeepsFocus(dialog, "Signing out…");

		await expectDismissed("alertdialog");
		await waitFor(async () => expect(opener).toHaveFocus());
	},
});
