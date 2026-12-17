import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { daysBefore } from "@/stories/story-clock";

import { RestoreNoticeBanner } from "./RestoreNoticeBanner";

const meta = preview.meta({
	component: RestoreNoticeBanner,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: { status: "shown", restorePoint: daysBefore(2) },
		onDismiss: fn(),
	},
});

/** The notice after a restore. Dismiss hides it on every device. */
export const Shown = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/Hephaestus was restored to \d+ \w+ \d{4}\./u)).toBeVisible();
		await expect(
			canvas.getByText(/Settings, disagreements and mutes that you changed/u),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Dismiss" }));
		await expect(args.onDismiss).toHaveBeenCalledOnce();
	},
});

/** The dismissal is on its way: one more press does nothing. */
export const Dismissing = meta.story({
	args: { state: { status: "shown", restorePoint: daysBefore(2), pending: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Dismiss" })).toBeDisabled();
	},
});

/** Nothing to show: never restored, an account created after the restore, or already dismissed. */
export const Empty = meta.story({
	args: { state: { status: "empty" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/restored/u)).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** The read is on its way. The page shows no placeholder for a note. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/restored/u)).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** The dismissal failed, so the notice stays and says so. */
export const DismissFailed = meta.story({
	args: { state: { status: "error", restorePoint: daysBefore(2) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not hide this notice.");
		await expect(canvas.getByRole("button", { name: "Dismiss" })).toBeEnabled();
	},
});
