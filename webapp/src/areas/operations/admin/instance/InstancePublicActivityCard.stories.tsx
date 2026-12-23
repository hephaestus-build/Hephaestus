import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { InstancePublicActivityCard } from "./InstancePublicActivityCard";

const meta = preview.meta({
	component: InstancePublicActivityCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: {
			status: "ready",
			allowed: false,
			defaultAllowed: false,
			usesDefault: false,
			pending: false,
		},
		onAllowedChange: fn(),
	},
});

const SWITCH = "Allow public activity pages";

export const Off = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Off. No workspace can publish a page.")).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", { name: SWITCH }));
		await expect(args.onAllowedChange).toHaveBeenCalledWith(true);
	},
});

export const On = meta.story({
	args: {
		state: {
			status: "ready",
			allowed: true,
			defaultAllowed: false,
			usesDefault: false,
			pending: false,
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("switch", { name: SWITCH })).toBeChecked();
		await userEvent.click(canvas.getByRole("switch", { name: SWITCH }));
		await expect(args.onAllowedChange).toHaveBeenCalledWith(false);
	},
});

/** The saved choice can be removed, so the default of the server applies again. */
export const BackToTheDefault = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Use the default (public activity pages)" }),
		);
		await expect(args.onAllowedChange).toHaveBeenCalledWith(null);
	},
});

export const Saving = meta.story({
	args: {
		state: {
			status: "ready",
			allowed: true,
			defaultAllowed: false,
			usesDefault: false,
			pending: true,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: SWITCH })).toHaveAttribute(
			"aria-readonly",
			"true",
		);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("switch")).toBeNull();
	},
});

export const Failed = meta.story({
	args: {
		state: { status: "error", pending: false, error: new Error("Network down"), onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Retry (public activity setting)" }),
		).toBeVisible();
	},
});

/** A failed refresh keeps the last setting, says so, and offers Retry. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			allowed: true,
			defaultAllowed: false,
			usesDefault: false,
			pending: false,
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This setting may be out of date")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /Retry/u })).toBeEnabled();
		await expect(canvas.getByRole("switch", { name: SWITCH })).toBeChecked();
	},
});

/** A refused setting shows no switch and no retry that would be refused again. */
export const Refused = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 403 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("You do not have access to the public activity setting"),
		).toBeVisible();
		await expect(canvas.queryByRole("switch")).toBeNull();
		await expect(canvas.queryByRole("button", { name: /Retry/u })).toBeNull();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
});
