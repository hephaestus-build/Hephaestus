import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import type { SlackMonitoredChannel } from "@/api/types.gen";
import { Table, TableBody, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { expectSettledVisible } from "@/stories/overlay";
import { daysBefore } from "@/stories/story-clock";

import { SlackChannelRow } from "./SlackChannelRow";

const channel: SlackMonitoredChannel = {
	id: "1",
	slackTeamId: "T0000000000",
	slackChannelId: "C01ACTIVE001",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C01ACTIVE001",
		nativeLabel: "#team-standup",
	}),
	consentState: "ACTIVE",
	consentAnnouncedAt: daysBefore(2),
	pauseReason: null,
	archived: false,
	readersNotice: "NOT_POSTED",
	readersNoticeAt: null,
	createdAt: daysBefore(5),
};

/**
 * One allow-listed Slack channel. The consent state is rendered through the shared
 * `ConsentStateBadge`, so the row and the audit trail in the history sheet can never disagree
 * about what a state is called. Each state exposes only the transitions that are legal from it.
 */
const meta = preview.meta({
	component: SlackChannelRow,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<Table>
				<TableHeader>
					<TableRow>
						<TableHead>Channel</TableHead>
						<TableHead>Status</TableHead>
						<TableHead>Announced</TableHead>
						<TableHead className="w-0 text-right">
							<span className="sr-only">Actions</span>
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					<Story />
				</TableBody>
			</Table>
		),
	],
	args: {
		channel,
		onActivate: fn(),
		onPause: fn(),
		onResume: fn(),
		onRemove: fn(),
		onSetUpAgain: fn(),
		onPostReadersNotice: fn(),
		onViewHistory: fn(),
	},
});

/** An active channel without the notice says who can read it, and its menu posts the notice. */
export const ReadersNoticeNotPosted = meta.story({
	play: async ({ args, canvas }) => {
		canvas.getByText("Thread authors can read");
		await userEvent.click(canvas.getByRole("button", { name: /actions for/iu }));
		await userEvent.click(
			await screen.findByRole("menuitem", { name: "Post the readers notice…" }),
		);
		await expect(args.onPostReadersNotice).toHaveBeenCalledOnce();
	},
});

export const ReadersNoticePosting = meta.story({
	args: { channel: { ...channel, readersNotice: "POSTING" } },
	play: async ({ canvas }) => {
		canvas.getByText("Posting the readers notice…");
		await userEvent.click(canvas.getByRole("button", { name: /actions for/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: "Pause" }));
		await expect(
			screen.queryByRole("menuitem", { name: "Post the readers notice…" }),
		).not.toBeInTheDocument();
	},
});

export const ReadersNoticePosted = meta.story({
	args: { channel: { ...channel, readersNotice: "POSTED", readersNoticeAt: daysBefore(1) } },
	play: async ({ canvas }) => {
		canvas.getByText("Everyone in the channel can read");
	},
});

/** A failed post can be sent again from the menu. */
export const ReadersNoticeFailed = meta.story({
	args: { channel: { ...channel, readersNotice: "FAILED" } },
	play: async ({ canvas }) => {
		canvas.getByText("Readers notice not posted");
		await userEvent.click(canvas.getByRole("button", { name: /actions for/iu }));
		await expectSettledVisible(
			await screen.findByRole("menuitem", { name: "Post the readers notice…" }),
		);
	},
});

/** PENDING — allow-listed but nothing is read yet; the only lifecycle action is Activate. */
export const NotStarted = meta.story({
	args: {
		channel: {
			...channel,
			slackChannelId: "C02PENDING02",
			reference: exampleReference({
				kind: "chat.channel",
				provider: "SLACK",
				id: "C02PENDING02",
				nativeLabel: "#team-intro",
			}),
			consentState: "PENDING",
			consentAnnouncedAt: null,
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("Not started");
		// No announcement yet — the empty timestamp is the screen-reader-visible "Never", not an
		// aria-hidden em-dash that vanishes for assistive tech.
		canvas.getByText("Never");

		await userEvent.click(canvas.getByRole("button", { name: /actions for #team-intro/iu }));
		await expectSettledVisible(
			await screen.findByRole("menuitem", { name: /activate monitoring/iu }),
		);
		await expect(screen.queryByRole("menuitem", { name: /^pause$/iu })).not.toBeInTheDocument();
	},
});

/** ACTIVE — messages are being read; the row offers Pause, history and the destructive erase. */
export const Monitoring = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText("Monitoring");
		// The announced time is the shared ticking RelativeTime, exposed as a real tooltip button so
		// its absolute time is one hover away and reachable by keyboard.
		const announced = canvas.getByRole("button", { name: /ago$/iu });
		await expect(announced.tagName).toBe("BUTTON");

		await userEvent.click(canvas.getByRole("button", { name: /actions for #team-standup/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: /^pause$/iu }));
		await expect(
			screen.queryByRole("menuitem", { name: /activate monitoring/iu }),
		).not.toBeInTheDocument();
	},
});

/** PAUSED — reading stopped, collected data kept; Resume is the way back. */
export const Paused = meta.story({
	args: { channel: { ...channel, consentState: "PAUSED" } },
	play: async ({ canvas }) => {
		canvas.getByText("Paused");

		await userEvent.click(canvas.getByRole("button", { name: /actions for #team-standup/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: /^resume$/iu }));
	},
});

/** REVOKED — terminal. Nothing is left to erase, so only history and a fresh setup remain. */
export const Revoked = meta.story({
	args: { channel: { ...channel, consentState: "REVOKED" } },
	play: async ({ canvas }) => {
		canvas.getByText("Revoked");

		await userEvent.click(canvas.getByRole("button", { name: /actions for #team-standup/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: /set up again/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: /view history/iu }));

		await expect(
			screen.queryByRole("menuitem", { name: /activate monitoring/iu }),
		).not.toBeInTheDocument();
		await expect(screen.queryByRole("menuitem", { name: /^pause$/iu })).not.toBeInTheDocument();
		await expect(screen.queryByRole("menuitem", { name: /^resume$/iu })).not.toBeInTheDocument();
		await expect(
			screen.queryByRole("menuitem", { name: /remove and erase/iu }),
		).not.toBeInTheDocument();
	},
});

/**
 * ACTIVATING — activation queued, waiting for the outbox to deliver the announcement.
 * Removal and history stay available while the announcement waits for confirmation.
 */
export const Activating = meta.story({
	args: { channel: { ...channel, consentState: "ACTIVATING", consentAnnouncedAt: null } },
	play: async ({ canvas }) => {
		canvas.getByText("Activating");
		await userEvent.click(canvas.getByRole("button", { name: /actions for/iu }));
		await screen.findByRole("menuitem", { name: /view history/iu });
		screen.getByRole("menuitem", { name: /remove and erase/iu });
		await expect(
			screen.queryByRole("menuitem", { name: /activate monitoring|retry activation/iu }),
		).not.toBeInTheDocument();
	},
});

/**
 * FAILED — the outbox delivery failed; the row exposes Retry activation via the activation dialog,
 * plus View history and Remove, so the admin is never left with a channel they cannot clean up.
 */
export const ActivationFailed = meta.story({
	args: { channel: { ...channel, consentState: "FAILED", consentAnnouncedAt: null } },
	play: async ({ canvas }) => {
		canvas.getByText("Activation failed");

		await userEvent.click(canvas.getByRole("button", { name: /actions for #team-standup/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: /retry activation/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: /view history/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: /remove and erase/iu }));
		await expect(
			screen.queryByRole("menuitem", { name: /activate monitoring/iu }),
		).not.toBeInTheDocument();
	},
});

/** Slack supplied the channel ID without a name. */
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
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(/C01ACTIVE001/u).length).toBeGreaterThan(0);
	},
});

export const Unavailable = meta.story({
	args: { channel: { ...channel, reference: { availability: "UNAVAILABLE" } } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(channel.slackChannelId)).toBeNull();
		await expect(canvas.queryByText("#team-standup")).toBeNull();
	},
});
