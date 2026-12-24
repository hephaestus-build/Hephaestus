import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { InstanceSettings } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

import { SilentModeCard } from "./SilentModeCard";

const released: InstanceSettings = {
	etag: '"0"',
	silentModeEngaged: false,
	silentModeChangedAt: daysBefore(6),
	silentModeChangedByAccountId: 42,
};

const engaged: InstanceSettings = {
	etag: '"0"',
	silentModeEngaged: true,
	silentModeReason: "Investigating incident #42",
	silentModeChangedAt: hoursBefore(1),
	silentModeChangedByAccountId: 42,
};

const meta = preview.meta({
	component: SilentModeCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		settings: released,
		pending: false,
		onEngage: fn(),
		onRelease: fn(),
	},
});

export const Released = meta.story({
	play: async ({ args, canvas }) => {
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

export const Engaged = meta.story({
	args: { settings: engaged },
	play: async ({ args, canvas }) => {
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

export const Pending = meta.story({
	args: { settings: engaged, pending: true },
});

/** The latest read failed. The card shows the last known state, and silent mode can only be turned on. */
export const ReleaseUnavailable = meta.story({
	args: { settings: engaged, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /turn off silent mode/iu })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: /turn on silent mode/iu })).toBeEnabled();
	},
});

/** The first read has not answered. The brake does not wait for it. */
export const Reading = meta.story({
	args: { settings: undefined, reading: true, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Checking…")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /turn on silent mode/iu })).toBeEnabled();
	},
});

/** The settings could not be read at all. Silent mode can still be turned on. */
export const StateUnknown = meta.story({
	args: { settings: undefined, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unknown")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /turn on silent mode/iu })).toBeEnabled();
		await expect(canvas.queryByRole("button", { name: /turn off silent mode/iu })).toBeNull();
	},
});
