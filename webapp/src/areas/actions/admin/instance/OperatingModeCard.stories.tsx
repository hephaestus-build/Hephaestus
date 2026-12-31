import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { EmergencyStop, SilentMode } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

import { OperatingModeCard } from "./OperatingModeCard";

const released: SilentMode = {
	etag: '"0"',
	engaged: false,
	changedAt: daysBefore(6),
	changedByAccountId: 42,
};

const engaged: SilentMode = {
	etag: '"0"',
	engaged: true,
	reason: "Investigating incident #42",
	changedAt: hoursBefore(1),
	changedByAccountId: 42,
};

const running: EmergencyStop = { etag: '"none"', engaged: false };
const stopped: EmergencyStop = { etag: '"1"', engaged: true, stoppedAt: hoursBefore(1) };

const meta = preview.meta({
	component: OperatingModeCard,
	parameters: { layout: "padded" },
	args: {
		silentMode: released,
		stop: running,
		readerId: "7",
		pending: false,
		stopPending: false,
		onEngage: fn(),
		onRelease: fn(),
		onStop: fn(),
		onResume: fn(),
	},
});

export const Live = meta.story({
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Live")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /turn on silent mode/iu }));
		await userEvent.click(await screen.findByLabelText(/why are you silencing/iu));
		await userEvent.paste("Investigating incident #42");
		await userEvent.click(screen.getByRole("button", { name: /^turn on silent mode$/iu }));
		await expect(args.onEngage).toHaveBeenCalledWith(
			"Investigating incident #42",
			expect.any(Function),
		);
	},
});

export const Silent = meta.story({
	args: { silentMode: engaged },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Silent")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /turn off silent mode/iu }));
		const confirm = await screen.findByRole("button", { name: /^turn off silent mode$/iu });
		await userEvent.type(screen.getByLabelText(/to confirm/iu), "nope");
		await userEvent.click(confirm);
		await expect(args.onRelease).not.toHaveBeenCalled();
		await expectSettledVisible(await screen.findByText(/does not match/iu));

		await userEvent.clear(screen.getByLabelText(/to confirm/iu));
		await userEvent.type(screen.getByLabelText(/to confirm/iu), "turn off");
		await userEvent.click(confirm);
		await expect(args.onRelease).toHaveBeenCalled();
	},
});

/** An admin stops all work. The dialog says what ends and what stays. */
export const StopFromLive = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Stop Hephaestus…" }));
		const confirm = await screen.findByRole("button", { name: "Stop Hephaestus" });
		await expectSettledVisible(screen.getByText(/also turns on silent mode/u));
		await expect(args.onStop).not.toHaveBeenCalled();
		await userEvent.click(confirm);
		await expect(args.onStop).toHaveBeenCalledOnce();
	},
});

/** Silent mode cannot be turned off here: the server refuses that until the stop ends. */
export const Stopped = meta.story({
	args: { silentMode: engaged, stop: stopped },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Stopped")).toBeVisible();
		await expect(canvas.getByText(/stays on until an admin turns it off/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /silent mode/u })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Resume Hephaestus…" }));
		const confirm = await screen.findByRole("button", { name: "Resume Hephaestus" });
		await expectSettledVisible(screen.getByText(/nothing is sent until an admin turns it off/u));
		await userEvent.click(confirm);
		await expect(args.onResume).toHaveBeenCalledOnce();
	},
});

/** After the resume, reviews run again and nothing is sent. */
export const SilentAfterResume = meta.story({
	args: { silentMode: engaged, stop: { ...stopped, etag: '"2"', engaged: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Silent")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Turn off silent mode…" })).toBeEnabled();
		await expect(canvas.queryByRole("button", { name: "Resume Hephaestus…" })).toBeNull();
	},
});

export const StopPending = meta.story({
	args: { silentMode: engaged, stop: stopped, stopPending: true },
});

/** The latest read failed. Hephaestus can be stopped again, and not resumed. */
export const ResumeUnavailable = meta.story({
	args: { silentMode: engaged, stop: stopped, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Resume Hephaestus…" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Stop Hephaestus…" })).toBeEnabled();
	},
});

export const Pending = meta.story({
	args: { silentMode: engaged, pending: true },
});

/** The latest read failed. The card shows the last known state, and silent mode can only be turned on. */
export const ReleaseUnavailable = meta.story({
	args: { silentMode: engaged, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /turn off silent mode/iu })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: /turn on silent mode/iu })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Stop Hephaestus…" })).toBeEnabled();
	},
});

/** The first read has not answered. Neither brake waits for it. */
export const Reading = meta.story({
	args: { silentMode: undefined, stop: undefined, reading: true, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Checking…")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /turn on silent mode/iu })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Stop Hephaestus…" })).toBeEnabled();
	},
});

/** Whether Hephaestus is stopped could not be read, so the card does not claim silent mode either. */
export const StopUnknown = meta.story({
	args: { silentMode: engaged, stop: undefined, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unknown")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /turn off silent mode/iu })).toBeNull();
	},
});

/** The state could not be read at all. Both brakes still work. */
export const StateUnknown = meta.story({
	args: { silentMode: undefined, stop: undefined, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unknown")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /turn on silent mode/iu })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Stop Hephaestus…" })).toBeEnabled();
		await expect(canvas.queryByRole("button", { name: /turn off silent mode/iu })).toBeNull();
	},
});
