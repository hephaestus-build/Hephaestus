import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";
import { exampleReference } from "@/stories/integrations/test-data";

import type { ConnectionChannel } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";

import { ActivateChannelDialog } from "./ActivateChannelDialog";

const channel: ConnectionChannel = {
	nativeId: "C02PENDING02",
	channelId: "1",
	name: "team-standup",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C02PENDING02",
		nativeLabel: "#team-standup",
	}),
	state: "waiting",
	consent: "pending",
	archived: false,
	readersNotice: "not_posted",
	can: ["activate", "end"],
	version: "1.1",
};

/**
 * Affirmative-consent step before monitoring a Slack channel: a Dialog, not a Switch, because
 * activation posts a public announcement, begins reading the channel, and lets members
 * opt out. The dialog is portalled, so the plays query the document rather than the story canvas.
 */
const meta = preview.meta({
	component: ActivateChannelDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<ActivateChannelDialog
					{...args}
					channel={open ? args.channel : null}
					onOpenChange={onOpenChange}
				/>
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		channel,
		reviewModel: "ready",
		onOpenChange: fn(),
		onConfirm: fn(),
	},
});

/** Open — the consequences are spelled out and confirming reports the channel back. */
export const Open = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		dialog.getByText(/post a visible announcement/iu);
		dialog.getByText(/read the channel’s messages/iu);
		dialog.getByText(/opt out/iu);

		await userEvent.click(dialog.getByRole("button", { name: /activate monitoring/iu }));
		await expect(args.onConfirm).toHaveBeenCalledWith(channel);
	},
});

/** A rejected activation keeps the dialog open so the admin can retry. */
export const Rejected = meta.story({
	args: {
		onConfirm: fn(async () => {
			throw new Error("slack rejected the activation");
		}),
	},
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("button", { name: /activate monitoring/iu }));
		await expectSettledVisible(await screen.findByRole("dialog"));
	},
});

/** Closed — nothing is rendered until a channel is chosen for activation. */
export const Closed = meta.story({
	args: { channel: null },
	play: async () => {
		await expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
	},
});

/**
 * A failed activation: the dialog title and button reflect the retry intent,
 * and confirming reports the channel back so the activation can be queued again.
 */
export const Retry = meta.story({
	args: {
		channel: { ...channel, consent: "failed" },
	},
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		dialog.getByText(/retry activation for/iu);
		dialog.getByText(/post a visible announcement/iu);

		await userEvent.click(dialog.getByRole("button", { name: /^retry activation$/iu }));
		await expect(args.onConfirm).toHaveBeenCalledWith({ ...channel, consent: "failed" });
	},
});

export const MissingModel = meta.story({
	args: { reviewModel: "missing" },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		dialog.getByText(/can’t answer in this channel yet/iu);
		dialog.getByText(/choose a model for Practice reviews/iu);
		await expect(dialog.getByRole("button", { name: /activate monitoring/iu })).toBeEnabled();
	},
});

export const CheckingModel = meta.story({
	args: { reviewModel: "loading" },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("button", { name: /activate monitoring/iu })).toBeDisabled();
	},
});

export const ModelCheckFailed = meta.story({
	args: { reviewModel: "unknown" },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		dialog.getByText(/couldn’t check the review model/iu);
	},
});
