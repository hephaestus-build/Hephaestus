import { useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import type { DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTarget } from "@/areas/context/connections/lib/disconnect-target";
import { Button } from "@/components/ui/button";
import { toast } from "@/lib/toast";
import {
	endStandInRequests,
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { expectDialogFitsViewport } from "@/stories/reflow";

import { DISCONNECT_EFFECTS, exampleDisconnectTarget } from "./disconnect-fixtures";
import { DisconnectDialog, type DisconnectDialogProps } from "./DisconnectDialog";

const target = exampleDisconnectTarget("GITLAB", "GitLab");

const meta = preview.meta({
	component: DisconnectDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<DisconnectDialog {...args} target={open ? args.target : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		target,
		kind: "GITLAB",
		effects: DISCONNECT_EFFECTS.GITLAB,
		onConfirm: fn(),
		onClose: fn(),
	},
});

export const GitLab = meta.story({
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByText("Still to do in GitLab")).toBeVisible();
		await expect(within(dialog).queryByText(/revokes its access token/u)).toBeNull();
	},
});

/** Only this connection holds the group or project access token, so nothing is left to do in GitLab. */
export const GitLabTokenThatEnds = meta.story({
	args: { effects: { ...DISCONNECT_EFFECTS.GITLAB, atProvider: [] } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveAccessibleDescription(
			/revokes its access token in GitLab, but not while silent mode is on\. Everything else that uses a revoked token loses access\./u,
		);
		await expect(within(dialog).queryByText("Still to do in GitLab")).toBeNull();
	},
});

/** Hephaestus removes the app installation itself, so nothing is left to do on GitHub. */
export const GitHubApp = meta.story({
	args: {
		kind: "GITHUB",
		managedAtProvider: true,
		target: exampleDisconnectTarget("GITHUB", "GitHub"),
		effects: DISCONNECT_EFFECTS.GITHUB_APP,
	},
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitHub?" });
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveAccessibleDescription(/The app stays installed on GitHub\./u);
		await expect(within(dialog).getByText("Activity from this connection")).toBeVisible();
		await expect(within(dialog).queryByText("Still to do in GitHub")).toBeNull();
	},
});

/** A token stays valid until the admin revokes it. */
export const GitHubToken = meta.story({
	args: {
		kind: "GITHUB",
		managedAtProvider: false,
		target: exampleDisconnectTarget("GITHUB", "GitHub"),
		effects: DISCONNECT_EFFECTS.GITHUB_TOKEN,
	},
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitHub?" });
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByText("Revoke the access token yourself if nothing else uses it."),
		).toBeVisible();
	},
});

/** Colleagues lose answers too, so the list says how far back they go. */
export const Slack = meta.story({
	args: {
		kind: "SLACK",
		target: exampleDisconnectTarget("SLACK", "Slack"),
		effects: DISCONNECT_EFFECTS.SLACK,
	},
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect Slack?" });
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByText(/^Everyone’s answers from Hephaestus that could have used/u),
		).toBeVisible();
	},
});

/** Slack removed the app itself. The data waits for its date, and an admin erases it earlier. */
export const DataOfAnEndedConnection = meta.story({
	args: {
		kind: "SLACK",
		target: exampleDisconnectTarget("SLACK", "Slack"),
		ended: true,
		effects: { ...DISCONNECT_EFFECTS.SLACK, atProvider: [] },
	},
	play: async ({ args, userEvent }) => {
		const dialog = await screen.findByRole("alertdialog", { name: "Erase Slack data now?" });
		await expectSettledVisible(dialog);
		await expect(within(dialog).queryByText(/stops reading/u)).toBeNull();
		await expect(within(dialog).queryByText("Still to do in Slack")).toBeNull();
		await expect(within(dialog).getByText(/connect the same Slack workspace again/u)).toBeVisible();
		await userEvent.click(within(dialog).getByRole("button", { name: "Erase Slack data" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith(args.target);
		await expectDismissed("alertdialog");
		const trigger = screen.getByRole("button", { name: "Open dialog" });
		await userEvent.click(trigger);
		await expectSettledVisible(
			await screen.findByRole("alertdialog", { name: "Erase Slack data now?" }),
		);
		await userEvent.keyboard("{Escape}");
		await expectDismissed("alertdialog");
		await expect(trigger).toHaveFocus();
	},
});

export const Outline = meta.story({
	args: {
		kind: "OUTLINE",
		target: exampleDisconnectTarget("OUTLINE", "Outline"),
		effects: DISCONNECT_EFFECTS.OUTLINE,
	},
});

export const Dark = meta.story({
	args: {
		kind: "SLACK",
		target: exampleDisconnectTarget("SLACK", "Slack"),
		effects: DISCONNECT_EFFECTS.SLACK,
	},
	globals: { theme: "dark" },
});

/** The longest list, at the reflow width. */
export const Narrow = meta.story({
	args: {
		kind: "SLACK",
		target: exampleDisconnectTarget("SLACK", "Slack"),
		effects: DISCONNECT_EFFECTS.SLACK,
	},
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect Slack?" });
		await expectSettledVisible(dialog);
		await expectDialogFitsViewport(dialog);
	},
});

/** A newer server can erase data that this page has no words for. The list then says that it is not complete. */
export const UnknownCategory = meta.story({
	args: {
		effects: {
			erased: ["PRACTICE_RESULTS", "A_NEW_CATEGORY", "ANOTHER_NEW_CATEGORY"],
			kept: ["WORKSPACE"],
			atProvider: ["A_NEW_STEP"],
		} satisfies DisconnectEffects,
	},
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByText(/^More data than this page can name\./u)).toBeVisible();
		await expect(
			within(dialog).getByText(/^Another step that this page cannot name/u),
		).toBeVisible();
	},
});

/** The server gave no list, so the dialog says that it is missing and does not guess one. */
export const NoList = meta.story({
	args: { effects: undefined },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveAccessibleDescription(/The list of affected data is unavailable/u);
		await expect(within(dialog).queryByText("Erased now")).toBeNull();
	},
});

/** The caller's part: its button opens the dialog, shows the running disconnect and stays when it fails. */
function Caller({
	fails = false,
	...args
}: Omit<DisconnectDialogProps, "target"> & { fails?: boolean }) {
	const [confirming, setConfirming] = useState<DisconnectTarget | null>(null);
	const [pending, setPending] = useState(false);
	return (
		<>
			<Button variant="destructive-outline" pending={pending} onClick={() => setConfirming(target)}>
				{pending ? "Disconnecting…" : "Disconnect GitLab…"}
			</Button>
			<DisconnectDialog
				{...args}
				target={confirming}
				onClose={() => {
					args.onClose();
					setConfirming(null);
				}}
				onConfirm={(confirmed) => {
					args.onConfirm(confirmed);
					setPending(true);
					void standInRequest().then(() => {
						setPending(false);
						if (fails) {
							toast.error("Couldn’t disconnect GitLab", {
								description: "GitLab did not answer.",
							});
						}
					});
				}}
			/>
		</>
	);
}

/** Cancel and Escape start nothing. A confirm closes the dialog, and focus goes to the button that waits. */
export const ByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: ({ target: _target, ...args }) => <Caller {...args} />,
	play: async ({ args, canvas, canvasElement, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Disconnect GitLab…" });
		await openConfirmByKeyboard(trigger, "Disconnect GitLab?");
		await userEvent.keyboard("{Enter}");
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(args.onConfirm).not.toHaveBeenCalled();

		await userEvent.keyboard("{Enter}");
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await waitFor(async () =>
			expect(within(dialog).getByRole("button", { name: "Cancel" })).toHaveFocus(),
		);
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Disconnect GitLab" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith(args.target);
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expectPendingKeepsFocus(canvasElement, "Disconnecting…");
	},
});

/** While the disconnect runs, the dialog is gone and the button says so. */
export const Pending = meta.story({
	render: ({ target: _target, ...args }) => <Caller {...args} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect GitLab…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Disconnect GitLab" }));
		await expectDismissed("alertdialog");
		await expect(canvas.getByRole("button", { name: "Disconnecting…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A disconnect that fails says why in a toast, and the button is ready to try again. */
export const Failed = meta.story({
	render: ({ target: _target, ...args }) => <Caller {...args} fails />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect GitLab…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Disconnect GitLab" }));
		await expectDismissed("alertdialog");
		endStandInRequests();
		await expect(await screen.findByText("Couldn’t disconnect GitLab")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Disconnect GitLab…" })).toBeEnabled();
	},
});
