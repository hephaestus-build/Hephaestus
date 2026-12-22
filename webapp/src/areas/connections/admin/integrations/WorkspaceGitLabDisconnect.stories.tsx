import { useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";

import { WorkspaceGitLabDisconnect } from "./WorkspaceGitLabDisconnect";
import { SCM_TOKEN_HEADING_ID } from "./WorkspaceScmTokenSettings";

const target = { connectionId: 7, etag: '"3"' };
const onDisconnect = fn(async () => undefined);
const onRejectedDisconnect = fn(async () => {
	throw new Error("GitLab did not answer");
});

const meta = preview.meta({
	component: WorkspaceGitLabDisconnect,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { target, onDisconnect, isDisconnecting: false },
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect GitLab…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await expectSettledVisible(dialog);
		await expect(onDisconnect).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Disconnect GitLab" }));
		await expect(onDisconnect).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
	},
});

/** Pending, not disabled: the button stays focusable and starts nothing. */
export const Disconnecting = meta.story({
	args: { isDisconnecting: true },
	play: async ({ canvas }) => {
		const disconnecting = canvas.getByRole("button", { name: "Disconnecting…" });
		await expect(disconnecting).toHaveAttribute("aria-disabled", "true");
		disconnecting.focus();
		await expect(disconnecting).toHaveFocus();
	},
});

/**
 * The page's part: the disconnect runs, the page reads GitLab as disconnected, and this card leaves
 * before the request resolves. The token card, where GitLab connects again, stays.
 */
function DisconnectThatEnds({ request }: { request: () => Promise<void> }) {
	const [state, setState] = useState<"connected" | "disconnecting" | "disconnected">("connected");
	return (
		<div className="space-y-4">
			<h2 id={SCM_TOKEN_HEADING_ID} tabIndex={-1} className="font-medium">
				Personal access token
			</h2>
			{state !== "disconnected" && (
				<WorkspaceGitLabDisconnect
					target={target}
					isDisconnecting={state === "disconnecting"}
					onDisconnect={async () => {
						setState("disconnecting");
						await request();
						await standInRequest();
						setState("disconnected");
					}}
				/>
			)}
		</div>
	);
}

/**
 * Disconnecting from the keyboard. Escape closes only the confirmation and returns focus to its
 * button. A confirmed disconnect keeps focus on the action while it runs. Then the card and its
 * dialog leave, and focus goes to the token card's heading, not to the page.
 */
export const DisconnectByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => <DisconnectThatEnds request={async () => args.onDisconnect(target)} />,
	play: async ({ args, canvas, userEvent }) => {
		const dialog = await openConfirmByKeyboard(
			canvas.getByRole("button", { name: "Disconnect GitLab…" }),
			"Disconnect GitLab?",
		);
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Disconnect GitLab" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onDisconnect).toHaveBeenCalledOnce();
		await expectPendingKeepsFocus(dialog, "Disconnecting…");

		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Personal access token" })).toHaveFocus(),
		);
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

/** A disconnect that fails keeps the dialog open, so the admin can try again from where they were. */
export const DisconnectRejected = meta.story({
	args: { onDisconnect: onRejectedDisconnect },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect GitLab…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await expectSettledVisible(dialog);
		await userEvent.click(within(dialog).getByRole("button", { name: "Disconnect GitLab" }));
		await expect(onRejectedDisconnect).toHaveBeenCalledOnce();
		await expect(screen.getByRole("alertdialog", { name: "Disconnect GitLab?" })).toBeVisible();
	},
});
