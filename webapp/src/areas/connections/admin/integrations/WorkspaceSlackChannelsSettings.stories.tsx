import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import type { SlackMonitoredChannel } from "@/api/types.gen";
import { expectPendingKeepsFocus, standInRequest } from "@/stories/confirm-by-keyboard";
import { expectDismissed } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";

import { WorkspaceSlackChannelsSettings } from "./WorkspaceSlackChannelsSettings";

/**
 * Admin surface to allow-list Slack channels and drive their per-channel consent lifecycle.
 * Mutations are mocked with `fn()`. The consent history comes in as props, as the route reads it.
 */
const meta = preview.meta({
	component: WorkspaceSlackChannelsSettings,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready" },
		hasSlackConnection: true,
		channels: [],
		channelCandidates: [],
		onRegisterChannel: fn(),
		onUpdateConsent: fn(),
		onRemoveChannel: fn(),
		readersNotice: {
			selection: null,
			text: { status: "ready", paragraphs: ["Everyone who can open this channel can read it."] },
			onOpen: fn(),
			onOpenChange: fn(),
			onPost: fn(),
		},
		consentHistory: { status: "ready", events: [] },
		onHistoryOpenChange: fn(),
	},
});

const pending: SlackMonitoredChannel = {
	id: "1",
	slackChannelId: "C01PENDING01",
	slackTeamId: "T0000000000",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C01PENDING01",
		nativeLabel: "#team-intro",
	}),
	consentState: "PENDING",
	consentAnnouncedAt: null,
	pauseReason: null,
	archived: false,
	readersNotice: "NOT_POSTED",
	readersNoticeAt: null,
	createdAt: daysBefore(3),
};

const active: SlackMonitoredChannel = {
	id: "2",
	slackChannelId: "C02ACTIVE002",
	slackTeamId: "T0000000000",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C02ACTIVE002",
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

const paused: SlackMonitoredChannel = {
	id: "3",
	slackChannelId: "C03PAUSED003",
	slackTeamId: "T0000000000",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C03PAUSED003",
		nativeLabel: "#team-random",
	}),
	consentState: "PAUSED",
	consentAnnouncedAt: daysBefore(4),
	pauseReason: null,
	archived: false,
	readersNotice: "NOT_POSTED",
	readersNoticeAt: null,
	createdAt: daysBefore(6),
};

const revoked: SlackMonitoredChannel = {
	id: "4",
	slackChannelId: "C04REVOKED04",
	slackTeamId: "T0000000000",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C04REVOKED04",
		nativeLabel: "#team-legacy",
	}),
	consentState: "REVOKED",
	consentAnnouncedAt: daysBefore(9),
	pauseReason: null,
	archived: false,
	readersNotice: "NOT_POSTED",
	readersNoticeAt: null,
	createdAt: daysBefore(10),
};

const activating: SlackMonitoredChannel = {
	id: "5",
	slackChannelId: "C05ACTIVAT05",
	slackTeamId: "T0000000000",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C05ACTIVAT05",
		nativeLabel: "#team-announcements",
	}),
	consentState: "ACTIVATING",
	consentAnnouncedAt: null,
	pauseReason: null,
	archived: false,
	readersNotice: "NOT_POSTED",
	readersNoticeAt: null,
	createdAt: daysBefore(1),
};

const failed: SlackMonitoredChannel = {
	id: "6",
	slackChannelId: "C06FAILED006",
	slackTeamId: "T0000000000",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C06FAILED006",
		nativeLabel: "#team-alerts",
	}),
	consentState: "FAILED",
	consentAnnouncedAt: null,
	pauseReason: null,
	archived: false,
	readersNotice: "NOT_POSTED",
	readersNoticeAt: null,
	createdAt: daysBefore(1),
};

/** Active channels without the notice are counted above the list, and one step opens its dialog. */
export const ReadersNoticeMissing = meta.story({
	args: {
		channels: [active, { ...active, id: "7", slackChannelId: "C07ACTIVE007" }, paused],
	},
	play: async ({ args, canvas }) => {
		canvas.getByText("2 channels have no notice about who can read them");
		await userEvent.click(canvas.getByRole("button", { name: "Post notice…" }));
		await expect(args.readersNotice.onOpen).toHaveBeenCalledWith(["C02ACTIVE002", "C07ACTIVE007"]);
	},
});

/** With the notice in every active channel, nothing asks for it. */
export const ReadersNoticeEverywhere = meta.story({
	args: { channels: [{ ...active, readersNotice: "POSTED", readersNoticeAt: daysBefore(1) }] },
	play: async ({ canvas }) => {
		canvas.getByText("Everyone in the channel can read");
		await expect(canvas.queryByRole("button", { name: "Post notice…" })).not.toBeInTheDocument();
	},
});

/** Mixed list — one of each active lifecycle state. */
export const Default = meta.story({
	args: { channels: [pending, active, paused] },
});

/** First run — no channels yet; the empty state offers an Add affordance. */
export const Empty = meta.story({
	args: { channels: [] },
	play: async ({ canvas }) => {
		canvas.getByText(/no channels monitored yet/iu);
		// Both the header button and the empty-state CTA are labelled "Add channel", so an empty
		// list must offer two of them — the CTA is not a relabelled header button.
		await expect(canvas.getAllByRole("button", { name: /add channel/iu }).length).toBeGreaterThan(
			1,
		);
	},
});

/** Every consent state visible at once — badge word+icon per state. */
export const AllStates = meta.story({
	args: { channels: [pending, active, paused, revoked, activating, failed] },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Not started").length).toBeGreaterThan(0);
		canvas.getByText("Monitoring");
		canvas.getByText("Paused");
		canvas.getByText("Revoked");
		canvas.getByText("Activating");
		canvas.getByText("Activation failed");
	},
});

/**
 * ACTIVATING — activation queued; the row offers no consent change while the outbox processes the
 * announcement. The admin must wait; there is nothing to retry yet.
 */
export const ActivatingChannel = meta.story({
	args: { channels: [activating] },
	play: async ({ canvas }) => {
		canvas.getByText("Activating");
		// The row waits for Slack to confirm the announcement. Its menu offers no consent change,
		// only the history and the removal that every started channel has.
		await userEvent.click(
			canvas.getByRole("button", { name: /actions for #team-announcements/iu }),
		);
		await screen.findByRole("menuitem", { name: /view history/iu });
		// `getByRole` fails on its own when the item is missing.
		screen.getByRole("menuitem", { name: /remove and erase/iu });
		for (const name of [
			/activate monitoring/iu,
			/retry activation/iu,
			/^pause$/iu,
			/^resume$/iu,
			/set up again/iu,
		]) {
			await expect(screen.queryByRole("menuitem", { name })).not.toBeInTheDocument();
		}
	},
});

/**
 * FAILED — the outbox delivery failed; the row exposes Retry activation via the activation dialog
 * so the admin can queue another attempt. The retry opens the same activation dialog but with
 * "Retry activation" title and button text.
 */
export const ActivationFailedChannel = meta.story({
	args: { channels: [failed] },
	play: async ({ args, canvas }) => {
		canvas.getByText("Activation failed");

		await userEvent.click(canvas.getByRole("button", { name: /actions for #team-alerts/iu }));
		await userEvent.click(await screen.findByRole("menuitem", { name: /retry activation/iu }));
		const dialog = await screen.findByRole("dialog");
		within(dialog).getByText(/retry activation for/iu);

		// Opening the dialog must not itself queue anything — the gate is the confirm.
		await expect(args.onUpdateConsent).not.toHaveBeenCalled();

		await userEvent.click(within(dialog).getByRole("button", { name: /^retry activation$/iu }));
		await expect(args.onUpdateConsent).toHaveBeenCalledWith({
			slackChannelId: failed.slackChannelId,
			consentState: "ACTIVE",
		});
	},
});

/**
 * No count of people who opted out: an admin could change their own choice in App Home and compare
 * the count before and after.
 */
export const NoOptOutCount = meta.story({
	args: { channels: [pending, active] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("columnheader", { name: /opted out/iu })).toBeNull();
	},
});

/** Slack supplied the channel ID without a name. */
export const NoChannelName = meta.story({
	args: {
		channels: [
			{
				id: "9",
				slackChannelId: "C09NONAMED09",
				slackTeamId: "T0000000000",
				reference: exampleReference({
					kind: "chat.channel",
					provider: "SLACK",
					id: "C09NONAMED09",
					nativeLabel: "C09NONAMED09",
				}),
				consentState: "ACTIVE",
				consentAnnouncedAt: daysBefore(1),
				pauseReason: null,
				archived: false,
				readersNotice: "NOT_POSTED",
				readersNoticeAt: null,
				createdAt: daysBefore(2),
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("C09NONAMED09").length).toBeGreaterThan(0);
	},
});

/**
 * Slack not connected — the section stays visible so an admin can discover what channel
 * monitoring does before installing the app, and points back at the connect card instead of
 * offering an Add button that could not work.
 */
export const NotConnected = meta.story({
	args: { hasSlackConnection: false, channels: [pending] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /add channel/iu })).not.toBeInTheDocument();
		canvas.getByText(/connect slack to monitor channels/iu);
		// The passed-in channel must not render while disconnected: the inert section shows only the
		// discovery copy, never a monitored-channel row the admin cannot act on.
		await expect(canvas.queryByText("#team-intro")).not.toBeInTheDocument();
	},
});

/** Activation is a deliberate confirm step — the row menu opens a consequences Dialog. */
export const ActivateConfirm = meta.story({
	args: { channels: [pending] },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /actions for #team-intro/iu }));
		await userEvent.click(await screen.findByRole("menuitem", { name: /activate monitoring/iu }));
		const dialog = await screen.findByRole("dialog");
		within(dialog).getByText(/post a visible announcement/iu);

		// Opening the dialog must not itself transition the channel — the gate is the confirm.
		await expect(args.onUpdateConsent).not.toHaveBeenCalled();

		await userEvent.click(within(dialog).getByRole("button", { name: /^activate monitoring$/iu }));
		await expect(args.onUpdateConsent).toHaveBeenCalledWith({
			slackChannelId: pending.slackChannelId,
			consentState: "ACTIVE",
		});
	},
});

/** Revoke is gated by a type-to-confirm AlertDialog that validates on submit. */
export const RevokeTypeToConfirm = meta.story({
	args: { channels: [active] },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /actions for #team-standup/iu }));
		await userEvent.click(await screen.findByRole("menuitem", { name: /remove and erase/iu }));
		const dialog = await screen.findByRole("alertdialog");

		// Enabled, but it will not erase anything until the ID matches — and it says so.
		const confirm = within(dialog).getByRole("button", { name: /remove and erase/iu });
		await expect(confirm).toBeEnabled();
		await userEvent.click(confirm);
		within(dialog).getByText(/that does not match/iu);
		await expect(args.onRemoveChannel).not.toHaveBeenCalled();

		await userEvent.type(within(dialog).getByLabelText(/to confirm/iu), active.slackChannelId);
		await expect(within(dialog).queryByText(/that does not match/iu)).not.toBeInTheDocument();

		await userEvent.click(within(dialog).getByLabelText(/reason/iu));
		await userEvent.paste("left the course");
		await userEvent.click(confirm);
		await expect(args.onRemoveChannel).toHaveBeenCalledWith({
			slackChannelId: active.slackChannelId,
			reason: "left the course",
		});
	},
});

/** Loading — skeleton rows while the channel list resolves. */
export const Loading = meta.story({
	args: { state: { status: "loading" }, channels: [] },
	play: async ({ canvas }) => {
		canvas.getByText(/and uses AI to record practice observations/iu);
		canvas.getByText("recent ones from before activation");
		await expect(canvas.getByRole("table", { name: "Slack channels", busy: true })).toBeVisible();
	},
});

/** The channel-list query failed — a distinct error panel with Retry, not the friendly empty state. */
export const LoadError = meta.story({
	args: {
		channels: [],
		state: { status: "error", pending: false, error: new Error("Network error"), onRetry: fn() },
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.queryByText(/no channels monitored yet/iu)).not.toBeInTheDocument();
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/couldn’t load the monitored channels/iu,
		);

		// Retry is wired, not decorative.
		await userEvent.click(canvas.getByRole("button", { name: /^retry$/iu }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledTimes(1);
	},
});

/** The channel list was refused: it says so, offers no Retry, and shows no channel. */
export const Refused = meta.story({
	args: {
		channels: [],
		state: { status: "error", pending: false, error: { status: 403 }, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		canvas.getByText("You do not have access to the monitored channels");
		await expect(canvas.queryByRole("button", { name: /^retry$/iu })).not.toBeInTheDocument();
		await expect(canvas.queryByText(/no channels monitored yet/iu)).not.toBeInTheDocument();
	},
});

/** A failed refresh keeps the channels last read, and their actions, under the failure. */
export const RefreshFailed = meta.story({
	args: {
		channels: [pending, active],
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("The monitored channels may be out of date");
		await expect(canvas.getByRole("button", { name: /^retry$/iu })).toBeEnabled();
		canvas.getByRole("button", { name: /actions for #team-standup/iu });
	},
});

export const RefreshRetrying = meta.story({
	args: {
		channels: [pending, active],
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: true, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		canvas.getByRole("button", { name: /actions for #team-standup/iu });
	},
});

/**
 * Slack's channel list could not be read. The monitored channels keep their actions, and the
 * failure appears in the Add dialog, where a channel is picked.
 */
export const CandidatesFailed = meta.story({
	args: {
		channels: [active],
		candidatesFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).not.toBeInTheDocument();
		canvas.getByRole("button", { name: /actions for #team-standup/iu });

		await userEvent.click(canvas.getByRole("button", { name: /add channel/iu }));
		const dialog = await screen.findByRole("dialog");
		within(dialog).getByText("Couldn’t load the channels from Slack");
		within(dialog).getByLabelText(/paste a channel link or id/iu);
	},
});

/** Removing a PENDING channel that never got past setup: no type-to-confirm, accurate copy. */
export const RemovePendingNothingCollected = meta.story({
	args: { channels: [pending] },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /actions for #team-intro/iu }));
		await userEvent.click(await screen.findByRole("menuitem", { name: /remove and erase/iu }));
		const dialog = await screen.findByRole("alertdialog");
		within(dialog).getByText(/nothing has been collected/iu);
		await expect(within(dialog).queryByLabelText(/to confirm/iu)).not.toBeInTheDocument();

		// No gate to clear: Remove goes straight through, with no reason recorded.
		await userEvent.click(within(dialog).getByRole("button", { name: /^remove$/iu }));
		await expect(args.onRemoveChannel).toHaveBeenCalledWith({
			slackChannelId: pending.slackChannelId,
			reason: undefined,
		});
	},
});

/**
 * The one channel control: a combobox. Search filters the list, disabled options keep a visible
 * reason, and a selection registers without the admin ever handling a raw channel id.
 */
export const AddChannelPicker = meta.story({
	args: {
		channels: [],
		channelCandidates: [
			{
				slackChannelId: "C05GENERAL5",
				channelName: "general",
				privateChannel: false,
				member: true,
				archived: false,
			},
			{
				slackChannelId: "C06STANDUP6",
				channelName: "team-standup",
				privateChannel: true,
				member: true,
				archived: true,
			},
		],
	},
	play: async ({ args, canvas }) => {
		const [headerAddChannel] = canvas.getAllByRole("button", { name: /add channel/iu });
		if (!headerAddChannel) {
			throw new Error("No control to add a channel was rendered");
		}
		await userEvent.click(headerAddChannel);
		const dialog = await screen.findByRole("dialog");

		// The options live in the combobox's popover — open it. (The popover is portalled, so
		// the options are queried from the document, not from the dialog subtree.)
		await userEvent.click(within(dialog).getByRole("combobox", { name: /^channel$/iu }));

		// The archived channel is a disabled option with a reason, not silently missing.
		await expect(await screen.findByRole("option", { name: /team-standup/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		screen.getByText(/^archived$/iu);

		// Searching narrows the option list instead of scrolling a flat button list.
		await userEvent.type(
			screen.getByRole("combobox", { name: /search available slack channels/iu }),
			"general",
		);
		screen.getByRole("option", { name: /general/iu });
		await expect(screen.queryByRole("option", { name: /team-standup/iu })).not.toBeInTheDocument();

		// Picking an option and submitting registers the channel — the admin never handles a raw id.
		await userEvent.click(screen.getByRole("option", { name: /general/iu }));
		await userEvent.click(within(dialog).getByRole("button", { name: /^add channel$/iu }));
		await expect(args.onRegisterChannel).toHaveBeenCalledWith({
			slackChannelId: "C05GENERAL5",
			channelName: "general",
		});
	},
});

/** Mutation error — a rejected register keeps the dialog open so the admin can retry. */
export const MutationError = meta.story({
	args: {
		channels: [],
		onRegisterChannel: fn(async () => {
			throw new Error("slack rejected the channel");
		}),
	},
	play: async ({ canvas }) => {
		// Empty list ⇒ both a header button and an empty-state CTA; open via the header one.
		const [headerAddChannel] = canvas.getAllByRole("button", { name: /add channel/iu });
		if (!headerAddChannel) {
			throw new Error("No control to add a channel was rendered");
		}
		await userEvent.click(headerAddChannel);
		const dialog = await screen.findByRole("dialog");
		await userEvent.type(
			within(dialog).getByLabelText(/paste a channel link or id/iu),
			"C0974LJBPBK",
		);
		await userEvent.click(within(dialog).getByRole("button", { name: /^add channel$/iu }));
		// Rejected mutation ⇒ the dialog stays open for a retry.
		await waitFor(async () => expect(screen.getByRole("dialog")).toBeVisible());
	},
});

/**
 * Removing a channel with collected data from the keyboard, through the row's menu. Escape closes
 * only the confirmation and returns focus to the row. The channel ID is typed into its field, and a
 * confirmed removal keeps focus on the action while it runs. Then the row and its dialog leave, and
 * focus goes to the section's heading, not to the page.
 */
export const RemoveByKeyboard = meta.story({
	args: { channels: [active, paused] },
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={args.channels}>
			{(channels, setChannels) => (
				<WorkspaceSlackChannelsSettings
					{...args}
					channels={channels}
					onRemoveChannel={async (input) => {
						await args.onRemoveChannel(input);
						await standInRequest();
						setChannels(channels.filter((c) => c.slackChannelId !== input.slackChannelId));
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		const label = "#team-standup";
		const actions = canvas.getByRole("button", { name: `Actions for ${label}` });
		const openRemove = async () => {
			actions.focus();
			await userEvent.keyboard("{Enter}");
			const remove = await screen.findByRole("menuitem", { name: /remove and erase/iu });
			await userEvent.keyboard("{End}");
			await waitFor(async () => expect(remove).toHaveFocus());
			await userEvent.keyboard("{Enter}");
			const dialog = await screen.findByRole("alertdialog");
			await waitFor(async () =>
				expect(within(dialog).getByRole("button", { name: "Cancel" })).toHaveFocus(),
			);
			return dialog;
		};

		await openRemove();
		await userEvent.keyboard("{Escape}");
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(actions).toHaveFocus());

		const dialog = await openRemove();
		await userEvent.tab({ shift: true });
		await userEvent.tab({ shift: true });
		await expect(within(dialog).getByLabelText(/to confirm/iu)).toHaveFocus();
		await userEvent.keyboard(active.slackChannelId);
		await userEvent.tab();
		await userEvent.tab();
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Remove and erase" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onRemoveChannel).toHaveBeenCalledWith({
			slackChannelId: active.slackChannelId,
			reason: undefined,
		});
		await expectPendingKeepsFocus(dialog, "Removing…");

		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Slack channel monitoring" })).toHaveFocus(),
		);
		await expect(screen.queryByRole("alertdialog")).toBeNull();
		await expect(canvas.queryByRole("button", { name: `Actions for ${label}` })).toBeNull();
	},
});
