import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Brand } from "./Brand";

const meta = preview.meta({
	component: Brand,
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component: "Choose a Figma wordmark or icon for the available space and background.",
			},
		},
	},
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "Sources" })).toBeVisible();
	},
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
