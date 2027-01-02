import { type ComponentProps, useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";

import { DISCONNECT_EFFECTS, exampleDisconnectTarget } from "./disconnect-fixtures";
import { WorkspaceConnectionDisconnect } from "./WorkspaceConnectionDisconnect";
import { SCM_CONNECTION_HEADING_ID } from "./WorkspaceRepositoryTokenSettings";

const target = exampleDisconnectTarget("GITLAB", "GitLab");

const meta = preview.meta({
	component: WorkspaceConnectionDisconnect,
	parameters: { layout: "padded" },
	args: {
		kind: "GITLAB",
		target,
		disconnectEffects: DISCONNECT_EFFECTS.GITLAB,
		onDisconnect: fn(),
		pending: false,
		focusAfterId: SCM_CONNECTION_HEADING_ID,
	},
});

export const GitLab = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect GitLab…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByText("Activity from this connection")).toBeVisible();
		await expect(
			within(dialog).getByText(/work that another connection or workspace also uses/u),
		).toBeVisible();
		await expect(args.onDisconnect).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Disconnect GitLab" }));
		await expect(args.onDisconnect).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
	},
});

/** A disconnect removes the app installation, and the card says how to change only the repositories. */
export const GitHubApp = meta.story({
	args: {
		kind: "GITHUB",
		managedAtProvider: true,
		target: exampleDisconnectTarget("GITHUB", "GitHub"),
		disconnectEffects: DISCONNECT_EFFECTS.GITHUB_APP,
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/change the app installation on GitHub instead/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect GitHub…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitHub?" });
		await expectSettledVisible(dialog);
		await userEvent.click(within(dialog).getByRole("button", { name: "Disconnect GitHub" }));
		await expect(args.onDisconnect).toHaveBeenCalledOnce();
		await expect(args.onDisconnect).toHaveBeenCalledWith(args.target);
		await expectDismissed("alertdialog");
	},
});

export const GitHubToken = meta.story({
	args: {
		kind: "GITHUB",
		managedAtProvider: false,
		target: exampleDisconnectTarget("GITHUB", "GitHub"),
		disconnectEffects: DISCONNECT_EFFECTS.GITHUB_TOKEN,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/replace the token above/u)).toBeVisible();
	},
});

/** Pending, not disabled: the button stays focusable and starts nothing. */
export const Disconnecting = meta.story({
	args: { pending: true },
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
function DisconnectThatEnds(props: ComponentProps<typeof WorkspaceConnectionDisconnect>) {
	const [state, setState] = useState<"connected" | "disconnecting" | "disconnected">("connected");
	return (
		<div className="space-y-4">
			<h2 id={SCM_CONNECTION_HEADING_ID} tabIndex={-1} className="font-medium">
				Access token
			</h2>
			{state !== "disconnected" && (
				<WorkspaceConnectionDisconnect
					{...props}
					pending={state === "disconnecting"}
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
			expect(canvas.getByRole("heading", { name: "Access token" })).toHaveFocus(),
		);
	},
});
