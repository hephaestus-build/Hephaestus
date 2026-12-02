import type { Meta, StoryObj } from "@storybook/react-vite";
import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";

import type { AdminAccountView } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed } from "@/stories/overlay";

import { AccountStatusDialog } from "./AccountStatusDialog";

const active: AdminAccountView = {
	id: 2,
	displayName: "Bob User",
	primaryEmail: "bob@example.com",
	appRole: "USER",
	status: "ACTIVE",
};
const blocked: AdminAccountView = {
	...active,
	id: 3,
	displayName: "Carol Blocked",
	status: "BLOCKED",
};

/** Confirms blocking or unblocking an account in the instance users table. */
const meta = {
	component: AccountStatusDialog,
	tags: ["autodocs"],
	args: { user: active, open: true, pending: false, onOpenChange: fn(), onConfirm: fn() },
} satisfies Meta<typeof AccountStatusDialog>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Block: Story = {
	play: async ({ args }) => {
		await screen.findByRole("alertdialog", { name: "Block Bob User?" });
		await userEvent.click(screen.getByRole("button", { name: "Block account" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(active);
	},
};

export const Unblock: Story = {
	args: { user: blocked },
	play: async ({ args }) => {
		await screen.findByRole("alertdialog", { name: "Unblock Carol Blocked?" });
		await userEvent.click(screen.getByRole("button", { name: "Unblock account" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(blocked);
	},
};

/** While the change saves, the action waits and says so. It stays focusable and starts nothing. */
export const Saving: Story = {
	args: { pending: true },
	play: async () => {
		const saving = await screen.findByRole("button", { name: "Blocking…" });
		await expect(saving).toHaveAttribute("aria-disabled", "true");
		saving.focus();
		await expect(saving).toHaveFocus();
	},
};

/** An account without a display name is named generically. */
export const NoName: Story = {
	args: { user: { ...active, displayName: undefined } },
	play: async () => {
		await screen.findByRole("alertdialog", { name: "Block this account?" });
	},
};

/** The page's part: a row's action opens the dialog, and it closes once the change is saved. */
function BlockThatCloses({ onConfirm }: { onConfirm: (user: AdminAccountView) => void }) {
	const [state, setState] = useState({ open: false, pending: false });
	return (
		<>
			<Button variant="outline" onClick={() => setState({ open: true, pending: false })}>
				Block Bob User…
			</Button>
			<AccountStatusDialog
				user={active}
				open={state.open}
				pending={state.pending}
				onOpenChange={(open) => setState((current) => ({ ...current, open }))}
				onConfirm={(user) => {
					onConfirm(user);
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
 * Blocking from the keyboard. Escape closes only the confirmation and returns focus to the control
 * that opened it. A confirmed block keeps focus on the action while it saves, and focus returns to
 * that control when the dialog closes.
 */
export const BlockByKeyboard: Story = {
	args: { open: false },
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => <BlockThatCloses onConfirm={args.onConfirm} />,
	play: async ({ args, canvas }) => {
		const opener = canvas.getByRole("button", { name: "Block Bob User…" });
		const dialog = await openConfirmByKeyboard(opener, "Block Bob User?");
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Block account" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onConfirm).toHaveBeenCalledWith(active);
		await expectPendingKeepsFocus(dialog, "Blocking…");

		await expectDismissed("alertdialog");
		await waitFor(async () => expect(opener).toHaveFocus());
	},
};
