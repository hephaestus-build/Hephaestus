import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Colors } from "./Colors";

const meta = preview.meta({
	component: Colors,
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component: "Compare editor colors in both themes and see which FigJam fills stay the same.",
			},
		},
	},
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((element) => element.textContent),
		).toEqual(["Color roles"]);
	},
});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
