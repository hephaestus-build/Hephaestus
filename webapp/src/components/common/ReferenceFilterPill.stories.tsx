import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { ReferenceFilterPill } from "./ReferenceFilterPill";

const meta = preview.meta({
	component: ReferenceFilterPill,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { label: "Actor", id: 7, onClear: fn() },
});

export const WithName = meta.story({
	args: { name: "Grace Hopper" },
	play: async ({ canvas }) => {
		canvas.getByText("Actor: Grace Hopper");
	},
});

export const IdOnly = meta.story({
	args: {},
	play: async ({ canvas }) => {
		canvas.getByText("Actor: #7");
	},
});

export const ClearsTheFilter = meta.story({
	args: { name: "Grace Hopper" },
	play: async ({ canvas, args }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: /clear actor filter \(Grace Hopper\)/iu }),
		);
		await expect(args.onClear).toHaveBeenCalledOnce();
	},
});
