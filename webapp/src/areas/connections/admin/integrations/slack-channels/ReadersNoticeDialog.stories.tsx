import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";
import { exampleReference } from "@/stories/integrations/test-data";

import type { SlackMonitoredChannel } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import { daysBefore } from "@/stories/story-clock";
import { pending } from "@/test/async";

import { ReadersNoticeDialog } from "./ReadersNoticeDialog";

function channel(id: string, nativeLabel: string): SlackMonitoredChannel {
	return {
		id,
		slackTeamId: "T0000000000",
		slackChannelId: id,
		reference: exampleReference({ kind: "chat.channel", provider: "SLACK", id, nativeLabel }),
		consentState: "ACTIVE",
		consentAnnouncedAt: daysBefore(2),
		pauseReason: null,
		archived: false,
		readersNotice: "NOT_POSTED",
		readersNoticeAt: null,
		createdAt: daysBefore(5),
	};
}
const standup = channel("C01STANDUP01", "#team-standup");
const design = channel("C02DESIGN002", "#design");

/**
 * The step before Hephaestus tells a channel who can read it: the words of the notice and the
 * channels that get it. The dialog is in a portal, so the plays query the document.
 */
const meta = preview.meta({
	component: ReadersNoticeDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<ReadersNoticeDialog
					{...args}
					selection={open ? args.selection : null}
					onOpenChange={onOpenChange}
				/>
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		selection: [standup.slackChannelId, design.slackChannelId],
		channels: [standup, design],
		text: {
			status: "ready",
			paragraphs: [
				"Hephaestus reads this channel for the practices of this workspace.",
				"From now on, everyone who can open this channel can read its threads in Hephaestus.",
			],
		},
		onOpenChange: fn(),
		onPost: fn(),
	},
});

/** Every channel that the dialog opened for is selected, and the request names them. */
export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		dialog.getByText(/everyone who can open this channel can read its threads in Hephaestus/u);
		await expect(dialog.getByRole("option", { name: /team-standup/u })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await userEvent.click(dialog.getByRole("option", { name: /design/u }));
		await userEvent.click(dialog.getByRole("button", { name: "Post in 1 channel" }));
		await expect(args.onPost).toHaveBeenCalledWith(["C01STANDUP01"]);
	},
});

/** Opened from the menu of one channel: the other channel is offered and not selected. */
export const OneChannel = meta.story({
	args: { selection: [design.slackChannelId] },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByRole("button", { name: "Post in 1 channel" }));
		await expect(dialog.getByRole("option", { name: /team-standup/u })).toHaveAttribute(
			"aria-selected",
			"false",
		);
	},
});

export const NothingSelected = meta.story({
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("option", { name: /team-standup/u }));
		await userEvent.click(dialog.getByRole("option", { name: /design/u }));
		await expect(dialog.getByRole("button", { name: "Post in 0 channels" })).toBeDisabled();
	},
});

/** Nothing is posted before its words are on screen. */
export const TextLoading = meta.story({
	args: { text: { status: "loading" } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("button", { name: "Post in 2 channels" })).toBeDisabled();
	},
});

export const TextLoadFailed = meta.story({
	args: {
		text: {
			status: "error",
			error: { status: 503, title: "Service Unavailable" },
			pending: false,
			onRetry: fn(),
		},
	},
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(await dialog.findByText("Couldn’t load the notice"));
		dialog.getByRole("button", { name: "Retry" });
		await expect(dialog.getByRole("button", { name: "Post in 2 channels" })).toBeDisabled();
	},
});

/** A channel whose last post failed says so and can get the notice again. */
export const LastPostFailed = meta.story({
	args: { channels: [standup, { ...design, readersNotice: "FAILED" }] },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByText("Previous attempt failed"));
	},
});

/** The request owns the dialog until the server answers. */
export const Posting = meta.story({
	args: { onPost: fn(async () => pending()) },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Post in 2 channels" }));
		await expectSettledVisible(await dialog.findByRole("button", { name: "Posting…" }));
		await expect(dialog.getByRole("button", { name: "Cancel" })).toBeDisabled();
	},
});
