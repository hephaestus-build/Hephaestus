import { useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { RestoreSend } from "@/api/types.gen";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";
import { hoursBefore, minutesBefore } from "@/stories/story-clock";

import {
	RestoreBarrierCard,
	type RestoreBarrierCardProps,
	type RestoreBarrierCardState,
	type RestoreBarrierView,
} from "./RestoreBarrierCard";

/** The server keeps microseconds, and the card sends this string back unchanged. */
const HELD_SINCE = `${hoursBefore(5).toISOString().slice(0, -1)}456Z`;

const LIFTED_AT = `${hoursBefore(2).toISOString().slice(0, -1)}789Z`;

function send(
	index: number,
	outcome: string,
	kind: string,
	extra: Partial<RestoreSend> = {},
): RestoreSend {
	return {
		id: `00000000-0000-4000-8000-${String(index).padStart(12, "0")}`,
		kind,
		outcome,
		createdAt: minutesBefore(330 + index),
		workspaceSlug: "course-team",
		...extra,
	};
}

const UP: RestoreBarrierView = {
	state: "UP",
	heldSince: HELD_SINCE,
	counts: [
		{ outcome: "PENDING", sends: 2 },
		{ outcome: "FOUND", sends: 1 },
		{ outcome: "LOCATED", sends: 1 },
		{ outcome: "REPEATS", sends: 2 },
		{ outcome: "SUPPRESSED", sends: 1 },
	],
	waitingSecurityEmails: 3,
	expiredEmails: 1,
	someNotListed: false,
	sends: [
		send(1, "PENDING", "WORK_COMMENT", { operation: "POST" }),
		send(2, "PENDING", "SLACK_NOTICE"),
		send(3, "FOUND", "SLACK_CONSENT", { workspaceSlug: undefined }),
		send(4, "REPEATS", "WORK_COMMENT", { operation: "EDIT" }),
		send(5, "SUPPRESSED", "EMAIL", { workspaceSlug: undefined }),
		send(6, "LOCATED", "WORK_COMMENT", { operation: "RETRACT" }),
		send(7, "REPEATS", "SLACK_REMOVE"),
	],
};

const LIFTED: RestoreBarrierView = {
	state: "LIFTED",
	heldSince: HELD_SINCE,
	liftedAt: LIFTED_AT,
	counts: [
		{ outcome: "ABSENT", sends: 1 },
		{ outcome: "FOUND", sends: 1 },
		{ outcome: "UNPROVEN", sends: 1 },
	],
	liftCounts: [
		{ outcome: "ABSENT", sends: 1 },
		{ outcome: "FOUND", sends: 1 },
		{ outcome: "UNPROVEN", sends: 1 },
	],
	waitingSecurityEmails: 0,
	expiredEmails: 0,
	someNotListed: false,
	sends: [
		send(1, "FOUND", "WORK_COMMENT", { operation: "POST" }),
		send(2, "ABSENT", "SLACK_NOTICE"),
		send(3, "UNPROVEN", "SLACK_NOTICE", { reason: "checks-stopped" }),
	],
};

const loadMore = fn();

function ready(
	barrier: RestoreBarrierView,
	more: Partial<MorePages> = {},
): Extract<RestoreBarrierCardState, { status: "ready" }> {
	return {
		status: "ready",
		barrier,
		hasMore: false,
		isLoadingMore: false,
		onLoadMore: loadMore,
		...more,
	};
}

const meta = preview.meta({
	component: RestoreBarrierCard,
	parameters: { layout: "padded" },
	args: {
		state: ready({
			state: "NONE",
			counts: [],
			waitingSecurityEmails: 0,
			expiredEmails: 0,
			someNotListed: false,
			sends: [],
		}),
		pending: false,
		onRefresh: fn(),
		onConfirm: fn(),
	},
});

const STOP = "Stop the checks…";
const HOLD = "Hold sends again…";

/** Before any restore the card says so in one line, and offers no stop. */
export const NoRestore = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("No messages held after a restore.")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: STOP })).toBeNull();
		await expect(canvas.queryByRole("button", { name: HOLD })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Refresh" }));
		await expect(args.onRefresh).toHaveBeenCalledOnce();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("table")).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Refresh" })).toBeNull();
	},
});

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the held sends")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry (held sends)" })).toBeVisible();
	},
});

/** While sends are held, each one shows what its check found, and the stop is offered. */
export const Holding = meta.story({
	args: { state: ready(UP) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Holding sends since/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Release the hold…" })).toBeNull();
		const table = canvas.getByRole("table", { name: "Held sends" });
		await expect(table).toBeVisible();
		await expect(canvas.getAllByRole("row")).toHaveLength(8);
		await expect(canvas.getByRole("cell", { name: "Feedback on the work" })).toBeVisible();
		const sent = within(table).getByRole("row", { name: /Slack channel announcement/u });
		await expect(
			within(sent).getByText("It took effect, so Hephaestus will not do it again."),
		).toBeVisible();
		await expect(canvas.getAllByText("Waiting for its check")).toHaveLength(3);
		await expect(canvas.getAllByText("Not shown")).toHaveLength(2);
		await expect(canvas.getByRole("button", { name: STOP })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: HOLD })).toBeNull();
	},
});

/** A long list shows one page and loads the next one on request. */
export const ManySends = meta.story({
	args: {
		state: ready(
			{
				...UP,
				counts: [{ outcome: "PENDING", sends: 120 }],
				sends: Array.from({ length: 50 }, (_, index) =>
					index % 2 === 0
						? send(index + 1, "PENDING", "SLACK_NOTICE")
						: send(index + 1, "PENDING", "WORK_COMMENT", { operation: "POST" }),
				),
			},
			{ hasMore: true },
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByRole("row")).toHaveLength(51);
		await userEvent.click(canvas.getByRole("button", { name: "Show more sends" }));
		await expect(loadMore).toHaveBeenCalled();
	},
});

/** A new hold leaves stopped sends alone. Confirming sends the time exactly as it was read. */
export const ConfirmTheStop = meta.story({
	args: { state: ready(UP) },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: STOP }));
		const dialog = await screen.findByRole("alertdialog", { name: "Stop the checks?" });
		await expect(dialog).toHaveTextContent("This does not restart a stopped send.");
		await expect(dialog).toHaveTextContent("stays listed as not proven");
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await userEvent.click(screen.getByRole("button", { name: "Stop the checks" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith({ action: "stop", heldSince: HELD_SINCE });
	},
});

/** Cancel at the question stops nothing. */
export const KeepWaiting = meta.story({
	args: { state: ready(UP) },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: STOP }));
		await userEvent.click(await screen.findByRole("button", { name: "Cancel" }));
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await expect(canvas.getByRole("button", { name: STOP })).toBeVisible();
	},
});

export const Stopping = meta.story({
	args: { state: ready(UP), pending: true },
	play: async ({ args, canvas, userEvent }) => {
		const stop = canvas.getByRole("button", { name: "Stopping…" });
		await userEvent.click(stop);
		await expect(screen.queryByRole("alertdialog")).toBeNull();
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

/** A send that was on its way keeps its check. The card says so when the answer arrives, and asks for a second stop. */
export const StillPending = meta.story({
	args: { state: ready(UP) },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<RestoreBarrierCard
					{...args}
					outcome={updated ? { status: "stopped", stopped: 1, stillPending: 1 } : undefined}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expectAlertUpdate(canvas, "1 send still waits for a check", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(canvas.getByText(/Stop the checks again after it ends/u)).toBeVisible();
	},
});

const CHECKED: RestoreBarrierView = {
	state: "UP",
	heldSince: HELD_SINCE,
	counts: LIFTED.counts,
	sends: LIFTED.sends,
	waitingSecurityEmails: 0,
	expiredEmails: 0,
	someNotListed: false,
};

export const ConfirmRelease = meta.story({
	args: { state: ready(CHECKED) },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: STOP })).toBeNull();
		const release = canvas.getByRole("button", { name: "Release the hold…" });
		await userEvent.click(release);
		await userEvent.click(await screen.findByRole("button", { name: "Cancel" }));
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await userEvent.click(release);
		const dialog = await screen.findByRole("alertdialog", { name: "Release the hold?" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Release the hold" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith({ action: "confirm", heldSince: HELD_SINCE });
	},
});

/** The request settles after the question has closed, as on the page. */
function ChangingBarrier({ state, ...props }: RestoreBarrierCardProps) {
	const [shown, setShown] = useState(state);
	const [pending, setPending] = useState(false);
	return (
		<RestoreBarrierCard
			{...props}
			state={shown}
			pending={pending}
			onConfirm={({ action }) => {
				setPending(true);
				setTimeout(() => {
					setShown(ready(action === "hold" ? CHECKED : LIFTED));
					setPending(false);
				}, 300);
			}}
		/>
	);
}

/** A change replaces its button, so the keyboard continues from the heading of the card. */
export const FocusAfterAChange = meta.story({
	args: { state: ready(LIFTED) },
	render: (args) => <ChangingBarrier {...args} />,
	play: async ({ canvas, userEvent }) => {
		const heading = canvas.getByRole("heading", { name: "Sends held after a restore" });
		for (const [open, confirm] of [
			[HOLD, "Hold sends again"],
			["Release the hold…", "Release the hold"],
		] as const) {
			await userEvent.click(canvas.getByRole("button", { name: open }));
			const dialog = await screen.findByRole("alertdialog");
			await userEvent.click(within(dialog).getByRole("button", { name: confirm }));
			await waitFor(async () => expect(heading).toHaveFocus());
		}
	},
});

export const ReleaseUnavailable = meta.story({
	args: { state: ready(CHECKED), outcome: { status: "unavailable", action: "confirm" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The hold could not be released")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Release the hold…" })).toBeEnabled();
	},
});

export const ReleaseAfterFailedRefresh = meta.story({
	args: {
		state: ready(CHECKED, {
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Release the hold…" })).toBeDisabled();
	},
});

export const Releasing = meta.story({
	args: { state: ready(CHECKED), pending: true },
});

/** Stopping checks leaves the hold in place. */
export const Stopped = meta.story({
	args: { state: ready(CHECKED), outcome: { status: "stopped", stopped: 1, stillPending: 0 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Checks stopped")).toBeVisible();
		await expect(
			canvas.getByText(/1 send will not be carried out. It stays listed/u),
		).toBeVisible();
		await expect(canvas.getByText("checks-stopped")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Release the hold…" })).toBeVisible();
	},
});

/** The answer 409: the hold ended or a new restore started after the read. The route has read the list again. */
export const BarrierChanged = meta.story({
	args: { state: ready(UP), outcome: { status: "changed", action: "stop" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The held sends changed")).toBeVisible();
		await expect(canvas.getByText(/Nothing was stopped/u)).toBeVisible();
	},
});

/** The answer 503: the stop could not be recorded, so nothing changed. */
export const TryAgainLater = meta.story({
	args: { state: ready(UP), outcome: { status: "unavailable", action: "stop" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing was stopped")).toBeVisible();
		await expect(canvas.getByText(/Try again in a moment/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: STOP })).toBeVisible();
	},
});

/** After the hold the card shows when it ended and the counts at that time, and offers no stop. */
export const Lifted = meta.story({
	args: { state: ready(LIFTED) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/The hold ended/u)).toBeVisible();
		await expect(canvas.getAllByText("Not proven")).toHaveLength(2);
		await expect(canvas.queryByRole("button", { name: STOP })).toBeNull();
		await expect(canvas.queryByText("Some sends are no longer listed")).toBeNull();
	},
});

/** The new hold starts from now. The two strings identify the lift that the admin saw. */
export const ConfirmTheHold = meta.story({
	args: { state: ready(LIFTED) },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: HOLD }));
		const dialog = await screen.findByRole("alertdialog", { name: "Hold sends again?" });
		await expect(dialog).toHaveTextContent("across every workspace");
		await expect(dialog).toHaveTextContent("Sends whose checks you stopped stay stopped.");
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Hold sends again" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith({
			action: "hold",
			heldSince: HELD_SINCE,
			liftedAt: LIFTED_AT,
		});
	},
});

export const CancelTheHold = meta.story({
	args: { state: ready(LIFTED) },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: HOLD }));
		const dialog = await screen.findByRole("alertdialog", { name: "Hold sends again?" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

export const StartingHold = meta.story({
	args: { state: ready(LIFTED), pending: true },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Starting hold…" }));
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

export const HeldAgain = meta.story({
	args: { state: ready(UP), outcome: { status: "held", marked: 7 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("New hold started")).toBeVisible();
		await expect(canvas.getByText("Hephaestus held 7 sends.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: STOP })).toBeVisible();
	},
});

export const NoSendsToHold = meta.story({
	args: { state: ready({ ...UP, counts: [], sends: [] }), outcome: { status: "held", marked: 0 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("There were no sends to hold.")).toBeVisible();
	},
});

export const HoldChanged = meta.story({
	args: { state: ready(UP), outcome: { status: "changed", action: "hold" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The held sends changed")).toBeVisible();
		await expect(canvas.getByText(/No new hold started/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: HOLD })).toBeNull();
	},
});

export const HoldUnavailable = meta.story({
	args: { state: ready(LIFTED), outcome: { status: "unavailable", action: "hold" } },
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No new hold started")).toBeVisible();
		await expect(canvas.getByText(/Try again in a moment/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: HOLD })).toBeVisible();
	},
});

/** Counts at the end of the hold that the list can no longer show are named, not hidden. */
export const LiftedSomeNotListed = meta.story({
	args: {
		state: ready({
			...LIFTED,
			liftCounts: [
				{ outcome: "ABSENT", sends: 1 },
				{ outcome: "FOUND", sends: 3 },
				{ outcome: "UNPROVEN", sends: 1 },
			],
			someNotListed: true,
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Some sends are no longer listed")).toBeVisible();
		await expect(canvas.getByText("3")).toBeVisible();
	},
});

/** A failed refresh keeps the last list, says so, and offers Retry. */
export const RefreshFailed = meta.story({
	args: {
		state: ready(UP, {
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This list may be out of date")).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Held sends" })).toBeVisible();
	},
});
