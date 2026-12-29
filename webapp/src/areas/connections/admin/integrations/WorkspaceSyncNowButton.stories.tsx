import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { SyncJob } from "@/api/types.gen";
import { minutesBefore } from "@/stories/story-clock";

import { WorkspaceSyncNowButton } from "./WorkspaceSyncNowButton";

const runningJob: SyncJob = {
	id: 1,
	type: "RECONCILIATION",
	trigger: "MANUAL",
	status: "RUNNING",
	cancelRequested: false,
	createdAt: minutesBefore(5),
};

const runningBackfill: SyncJob = { ...runningJob, id: 2, type: "BACKFILL" };

/**
 * The manual-sync trigger, and the only trigger on its card. Disabled while a job is already running
 * or a trigger is in flight, so a double-click can't enqueue a second run. It owns a visually-hidden
 * `aria-live` region because a plain button-label swap is not reliably announced — the region stays
 * empty before a run begins.
 *
 * `triggeringType` is a type rather than a flag because the split menu can start a backfill from this
 * same button: the announcement has to be able to name which operation started. Once the server has a
 * job, the announcement switches to naming *that* job — a backfill request that landed behind a
 * running reconciliation must not report the reconciliation as a backfill.
 */
const meta = preview.meta({
	component: WorkspaceSyncNowButton,
	parameters: { layout: "centered" },
	args: { onClick: fn() },
	argTypes: {
		triggeringType: {
			control: "select",
			options: [null, "RECONCILIATION", "BACKFILL"],
			description: "The operation this button just started, or null when idle.",
		},
	},
});

/** Idle — clickable, and the live region is silent before a run actually starts. */
export const Idle = meta.story({
	play: async ({ args, canvas }) => {
		await expect(canvas.queryByText(/starting/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByText(/in progress/iu)).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: /sync now/iu })).toHaveAttribute(
			"data-agent-confirm",
			"Starts a sync of this connection now.",
		);
		await userEvent.click(canvas.getByRole("button", { name: /sync now/iu }));
		await expect(args.onClick).toHaveBeenCalledTimes(1);
	},
});

/** Trigger in flight — the button is disabled and the live region announces the start. */
export const Triggering = meta.story({
	args: { triggeringType: "RECONCILIATION" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /starting/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		canvas.getByText("Starting reconciliation");
	},
});

/**
 * A backfill was started from the split menu. The button copy is the same "Starting…", but the
 * announcement names the operation the admin actually asked for — the reason this input is a type.
 */
export const TriggeringBackfill = meta.story({
	args: { triggeringType: "BACKFILL" },
	play: async ({ canvas }) => {
		canvas.getByText("Starting backfill");
	},
});

/** A job is already running — disabled and labelled "Syncing…", with the job named to assistive tech. */
export const ActiveJob = meta.story({
	args: { activeJob: runningJob },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /syncing/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		canvas.getByText("Reconciliation in progress");
	},
});

/** The server stopped during the sync, so nobody reads now. Another server continues the same job. */
export const WaitingToContinue = meta.story({
	args: { activeJob: { ...runningJob, status: "PENDING", startedAt: minutesBefore(5) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /waiting to continue/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		canvas.getByText("Reconciliation waiting to continue");
	},
});

export const AnnouncedByHeader = meta.story({
	args: { activeJob: runningJob, announce: false },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("status")).toBeNull();
	},
});

/**
 * The server is running a backfill. The announcement follows the *job*, not the trigger: whatever this
 * button was last pressed for, what is happening is a backfill and that is what gets said.
 */
export const ActiveBackfill = meta.story({
	args: { activeJob: runningBackfill, triggeringType: "RECONCILIATION" },
	play: async ({ canvas }) => {
		canvas.getByText("Backfill in progress");
		await expect(canvas.queryByText(/starting/iu)).not.toBeInTheDocument();
	},
});

/** A canceled run is still stopping and this surface cannot retry its type, so nothing is offered. */
export const Stopping = meta.story({
	args: { activeJob: { ...runningBackfill, cancelRequested: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /stopping/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		canvas.getByText("Backfill stopping");
	},
});

/**
 * A canceled backfill on a surface that can request a backfill: the admin may ask again, and the
 * server answers with whatever job it holds. The action names the run's own type.
 */
export const StoppingRecoverable = meta.story({
	args: { activeJob: { ...runningBackfill, cancelRequested: true }, onRecover: fn() },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /check and retry backfill/iu })).toBeEnabled();
		await expect(
			canvas.getByRole("button", { name: /check and retry backfill/iu }),
		).toHaveAttribute(
			"data-agent-confirm",
			"Asks the server to run the sync that is stopping again.",
		);
		canvas.getByText("Backfill stopping");
	},
});

/** The retry is in flight, so it cannot be sent twice. */
export const StoppingRecoveryPending = meta.story({
	args: {
		activeJob: { ...runningJob, cancelRequested: true },
		onRecover: fn(),
		triggeringType: "RECONCILIATION",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /checking/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Queued = meta.story({
	args: { activeJob: { ...runningJob, status: "PENDING" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Queued" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		canvas.getByText("Reconciliation queued");
	},
});
