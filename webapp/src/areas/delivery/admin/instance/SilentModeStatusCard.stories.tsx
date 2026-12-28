import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { hoursBefore } from "@/stories/story-clock";

import { SilentModeStatusCard } from "./SilentModeStatusCard";

const meta = preview.meta({
	component: SilentModeStatusCard,
	parameters: { layout: "padded" },
	args: {
		readerId: "7",
		state: { status: "ready", silentMode: { etag: '"0"', engaged: false } },
	},
});

/** Other settings can still prevent delivery when silent mode is off. */
export const Off = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Silent mode is off")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Manage silent mode" })).toHaveAttribute(
			"href",
			"/admin/settings#silent-mode",
		);
	},
});

export const Engaged = meta.story({
	args: {
		state: {
			status: "ready",
			silentMode: {
				etag: '"0"',
				engaged: true,
				changedAt: hoursBefore(2),
				changedByAccountId: 42,
			},
		},
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

const retry = fn();
export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Unknown")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
