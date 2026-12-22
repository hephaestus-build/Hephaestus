import { type ComponentProps, useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";

import { DISCONNECT_EFFECTS } from "./disconnect-fixtures";
import { WorkspaceGitLabDisconnect } from "./WorkspaceGitLabDisconnect";
import { SCM_TOKEN_HEADING_ID } from "./WorkspaceScmTokenSettings";

const target = { connectionId: 7, etag: '"3"' };

const meta = preview.meta({
	component: WorkspaceGitLabDisconnect,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		target,
		disconnectEffects: DISCONNECT_EFFECTS.GITLAB,
		onDisconnect: fn(),
		isDisconnecting: false,
	},
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect GitLab…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByText("The workspace’s activity history")).toBeVisible();
		await expect(args.onDisconnect).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Disconnect GitLab" }));
		await expect(args.onDisconnect).toHaveBeenCalledOnce();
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
 * The page's part: the disconnect runs, then the page reads GitLab as disconnected and this card
 * leaves. The token card, where GitLab connects again, stays.
 */
function DisconnectThatEnds(props: ComponentProps<typeof WorkspaceGitLabDisconnect>) {
	const [state, setState] = useState<"connected" | "disconnecting" | "disconnected">("connected");
	return (
		<div className="space-y-4">
			<h2 id={SCM_TOKEN_HEADING_ID} tabIndex={-1} className="font-medium">
				Personal access token
			</h2>
			{state !== "disconnected" && (
				<WorkspaceGitLabDisconnect
					{...props}
					isDisconnecting={state === "disconnecting"}
					onDisconnect={(confirmed) => {
						props.onDisconnect(confirmed);
						setState("disconnecting");
						void standInRequest().then(() => setState("disconnected"));
					}}
				/>
			)}
		</div>
	);
}

/**
 * Disconnecting from the keyboard. Escape closes only the confirmation and returns focus to its
 * button. A confirm closes it too, and the button keeps focus while the disconnect runs. Then the
 * card leaves, and focus goes to the token card's heading, not to the page.
 */
export const DisconnectByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => <DisconnectThatEnds {...args} />,
	play: async ({ args, canvas, canvasElement, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Disconnect GitLab…" });
		const dialog = await openConfirmByKeyboard(trigger, "Disconnect GitLab?");
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Disconnect GitLab" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onDisconnect).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expectPendingKeepsFocus(canvasElement, "Disconnecting…");

		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Personal access token" })).toHaveFocus(),
		);
	},
});
