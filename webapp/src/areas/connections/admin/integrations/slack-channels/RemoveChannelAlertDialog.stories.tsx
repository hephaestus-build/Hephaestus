import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";
import { exampleReference } from "@/stories/integrations/test-data";

import type { SlackMonitoredChannel } from "@/api/types.gen";

import { RemoveChannelAlertDialog } from "./RemoveChannelAlertDialog";

const active: SlackMonitoredChannel = {
	id: "1",
	slackTeamId: "T0000000000",
	slackChannelId: "C02ACTIVE002",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C02ACTIVE002",
		nativeLabel: "#team-standup",
	}),
	consentState: "ACTIVE",
	consentAnnouncedAt: new Date("2026-02-01T00:00:00Z"),
	pauseReason: null,
	archived: false,
	readersNotice: "NOT_POSTED",
	readersNoticeAt: null,
	createdAt: new Date("2026-01-01T00:00:00Z"),
};

/**
 * Terminal erase. A channel that never got past PENDING has nothing collected (no announcement
 * was ever posted), so it gets accurate copy and no type-to-confirm gate. Everything else does
 * — and the gate validates on submit with a stated reason rather than a dead button.
 *
 * The alert dialog is portalled, so the plays query the document rather than the story canvas.
 */
const meta = preview.meta({
	component: RemoveChannelAlertDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<RemoveChannelAlertDialog
					{...args}
					channel={open ? args.channel : null}
					onOpenChange={onOpenChange}
				/>
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		channel: active,
		onOpenChange: fn(),
		onConfirm: fn(),
		removedFocusId: "slack-channels-heading",
	},
});

/** Data was collected — the erase is gated by typing the stable channel ID. */
export const TypeToConfirm = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		dialog.getByText(/all messages collected/iu);
		dialog.getByText(/everyone in this workspace also loses the answers from Hephaestus/iu);

		const confirm = dialog.getByRole("button", { name: /remove and erase/iu });
		await userEvent.click(confirm);

		await expect(args.onConfirm).not.toHaveBeenCalled();
		dialog.getByText(/that does not match/iu);

		await userEvent.type(dialog.getByLabelText(/to confirm/iu), active.slackChannelId);
		await userEvent.click(dialog.getByLabelText(/reason/iu));
		await userEvent.paste("Course finished");
		await userEvent.click(confirm);

		await expect(args.onConfirm).toHaveBeenCalledWith({
			slackChannelId: active.slackChannelId,
			reason: "Course finished",
		});
	},
});

/** A wrong ID marks the field invalid and says so — it does not silently do nothing. */
export const ConfirmMismatch = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		const input = dialog.getByLabelText(/to confirm/iu);
		await userEvent.type(input, "C0-WRONG{Enter}");

		await expect(input).toHaveAttribute("aria-invalid", "true");
		dialog.getByText(/that does not match/iu);
		await expect(args.onConfirm).not.toHaveBeenCalled();

		// Correcting the value clears the invalid state — the error is not sticky.
		await userEvent.clear(input);
		await userEvent.type(input, active.slackChannelId);
		await expect(input).toBeValid();
		await expect(dialog.queryByText(/that does not match/iu)).not.toBeInTheDocument();
		await userEvent.keyboard("{Enter}");
		await expect(args.onConfirm).toHaveBeenCalledWith({
			slackChannelId: active.slackChannelId,
			reason: undefined,
		});
	},
});

/** PENDING — nothing was ever collected, so the copy says so and there is no gate. */
export const NothingCollected = meta.story({
	args: { channel: { ...active, consentState: "PENDING", consentAnnouncedAt: null } },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		dialog.getByText(/nothing has been collected/iu);
		await expect(dialog.queryByLabelText(/to confirm/iu)).not.toBeInTheDocument();

		await userEvent.click(dialog.getByRole("button", { name: /^remove$/iu }));
		await expect(args.onConfirm).toHaveBeenCalledWith({
			slackChannelId: active.slackChannelId,
			reason: undefined,
		});
	},
});

/** FAILED — activation never completed, so nothing was collected; same lighter copy as PENDING. */
export const ActivationFailed = meta.story({
	args: { channel: { ...active, consentState: "FAILED", consentAnnouncedAt: null } },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		dialog.getByText(/nothing has been collected/iu);
		await expect(dialog.queryByLabelText(/to confirm/iu)).not.toBeInTheDocument();

		await userEvent.click(dialog.getByRole("button", { name: /^remove$/iu }));
		await expect(args.onConfirm).toHaveBeenCalledWith({
			slackChannelId: active.slackChannelId,
			reason: undefined,
		});
	},
});

/** Closed — nothing is rendered until a channel is selected for removal. */
export const Closed = meta.story({
	args: { channel: null },
	play: async () => {
		await expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
	},
});
