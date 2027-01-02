import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Typography } from "./Typography";

const meta = preview.meta({
	component: Typography,
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Use these text sizes and time labels for files, board notes and captured evidence.",
			},
		},
	},
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((element) => element.textContent),
		).toEqual(["Type", "Words and time"]);
	},
});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
