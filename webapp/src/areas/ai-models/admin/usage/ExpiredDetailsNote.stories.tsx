import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { ExpiredDetailsNote } from "./ExpiredDetailsNote";

const meta = preview.meta({
	component: ExpiredDetailsNote,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { hasTables: true },
});

export const SomeDetailsLeft = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/tables include only calls with saved details/u)).toBeVisible();
	},
});

export const NoDetailsLeft = meta.story({
	args: { hasTables: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/details expire\.$/u)).toBeVisible();
	},
});
