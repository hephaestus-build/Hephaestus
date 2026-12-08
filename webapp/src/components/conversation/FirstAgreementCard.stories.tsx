import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import type { FirstAgreementItem } from "@/lib/first-agreement";

import { FirstAgreementCard } from "./FirstAgreementCard";

const REFLECTION: FirstAgreementItem = {
	kind: "weekly-reflection",
	schedule: { weekday: "FRIDAY", localTime: "16:00", timeZone: "Europe/Berlin" },
};

const meta = preview.meta({
	component: FirstAgreementCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: { status: "ready", items: [REFLECTION] },
		onSave: fn(),
		onDecline: fn(),
	},
});

/**
 * The weekly reflection, offered after the first useful interaction. It starts unticked, so Save
 * waits for a tick, and one Save sends every ticked item.
 */
export const WeeklyReflection = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const reflection = canvas.getByRole("checkbox", { name: "Weekly reflection" });
		await expect(reflection).not.toBeChecked();
		await expect(
			canvas.getByText(/Every Friday at 16:00 \(Europe\/Berlin\)/u, { exact: false }),
		).toBeVisible();
		const save = canvas.getByRole("button", { name: "Save" });
		await expect(save).toBeDisabled();
		await userEvent.click(reflection);
		await userEvent.click(save);
		await expect(args.onSave).toHaveBeenCalledWith([REFLECTION]);
		await expect(args.onDecline).not.toHaveBeenCalled();
	},
});

/** Not now declines every item at once, with nothing ticked. */
export const NotNow = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Not now" }));
		await expect(args.onDecline).toHaveBeenCalledOnce();
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

/** No item holds, such as on Our work after the person agreed a weekly reflection. */
export const NothingToChoose = meta.story({
	args: { state: { status: "ready", items: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Nothing to choose right now/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Save" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Not now" })).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("checkbox")).toBeNull();
		await expect(canvas.getByRole("region", { name: "What Hephaestus can do next" })).toBeVisible();
	},
});

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: new Error("Network down"), onRetry: fn(), pending: false },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load your choices")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(args.state.status === "error" ? args.state.onRetry : undefined).toHaveBeenCalled();
	},
});

export const Saving = meta.story({
	args: { state: { status: "ready", items: [REFLECTION], pending: "save" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Saving…" })).toBeVisible();
		await expect(canvas.getByRole("checkbox", { name: "Weekly reflection" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Not now" })).toBeDisabled();
	},
});

/** A failed save answered nothing: the card stays, says so, and the person can try again. */
export const SaveFailed = meta.story({
	args: {
		state: {
			status: "ready",
			items: [REFLECTION],
			failed: { title: "Service unavailable", status: 503 },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not save your choices")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Not now" })).toBeEnabled();
	},
});

/** At 320 px (400% zoom) the description wraps, and the buttons stay inside the page. */
export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("checkbox", { name: "Weekly reflection" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
