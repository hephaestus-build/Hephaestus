import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";
import { exampleReference } from "@/stories/integrations/test-data";

import type { SlackMonitoredChannel } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";

import { ActivateChannelDialog } from "./ActivateChannelDialog";

const channel: SlackMonitoredChannel = {
	id: "1",
	slackTeamId: "T0000000000",
	slackChannelId: "C02PENDING02",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C02PENDING02",
		nativeLabel: "#team-standup",
	}),
	consentState: "PENDING",
	consentAnnouncedAt: null,
	pauseReason: null,
	archived: false,
	readersNotice: "NOT_POSTED",
	readersNoticeAt: null,
	createdAt: new Date("2026-07-01T00:00:00Z"),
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
		onOpenChange: fn(),
		onConfirm: fn(),
	},
});

/** Open — the three consequences are spelled out and confirming reports the channel back. */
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

/** Falls back to the stable id when Slack never gave the channel a name. */
export const NoChannelName = meta.story({
	args: {
		channel: {
			...channel,
			reference: exampleReference({
				kind: "chat.channel",
				provider: "SLACK",
				id: "C02PENDING02",
				nativeLabel: "C02PENDING02",
			}),
		},
	},
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getAllByText(/C02PENDING02/u).length).toBeGreaterThan(0);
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
 * FAILED — the activation outbox failed; the dialog title and button reflect the retry intent,
 * and confirming reports the channel back so the activation can be queued again.
 */
export const Retry = meta.story({
	args: {
		channel: { ...channel, consentState: "FAILED" },
	},
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		dialog.getByText(/retry activation for/iu);
		dialog.getByText(/post a visible announcement/iu);

		await userEvent.click(dialog.getByRole("button", { name: /^retry activation$/iu }));
		await expect(args.onConfirm).toHaveBeenCalledWith({ ...channel, consentState: "FAILED" });
	},
});
