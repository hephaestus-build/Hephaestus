import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { SilentMode } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

import { SilentModeCard } from "./SilentModeCard";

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

const meta = preview.meta({
	component: SilentModeCard,
	parameters: { layout: "padded" },
	args: {
		silentMode: released,
		readerId: "7",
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
	args: { silentMode: engaged },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("link", { name: /how to verify silent mode/iu })).toHaveAttribute(
			"href",
			expect.stringContaining("/admin/silent-deployment#prove-silence"),
		);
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
	args: { silentMode: engaged, pending: true },
});

/** The latest read failed. The card shows the last known state, and silent mode can only be turned on. */
export const ReleaseUnavailable = meta.story({
	args: { silentMode: engaged, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /turn off silent mode/iu })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: /turn on silent mode/iu })).toBeEnabled();
	},
});

/** The first read has not answered. The brake does not wait for it. */
export const Reading = meta.story({
	args: { silentMode: undefined, reading: true, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Checking…")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /turn on silent mode/iu })).toBeEnabled();
	},
});

/** The state could not be read at all. Silent mode can still be turned on. */
export const StateUnknown = meta.story({
	args: { silentMode: undefined, releaseDisabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unknown")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /turn on silent mode/iu })).toBeEnabled();
		await expect(canvas.queryByRole("button", { name: /turn off silent mode/iu })).toBeNull();
	},
});
