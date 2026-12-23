import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ServerDefault } from "./ServerDefault";

const meta = preview.meta({
	component: ServerDefault,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		defaultOn: false,
		inUse: false,
		pending: false,
		subject: "public activity pages",
		onUse: fn(),
	},
});

const USE = "Use the default (public activity pages)";

/** An admin saved a choice. The button removes it. */
export const Chosen = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/The default of this server is off/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: USE }));
		await expect(args.onUse).toHaveBeenCalledOnce();
	},
});

/** No admin saved a choice, so there is nothing to remove. */
export const InUse = meta.story({
	args: { inUse: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/This is the default of this server/u)).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Saving = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: USE })).toBeDisabled();
	},
});
