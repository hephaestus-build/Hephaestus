import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { SpacingAndShape } from "./SpacingAndShape";

const meta = preview.meta({
	component: SpacingAndShape,
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Compare spacing, edges and shadows across the inspector, board tools and sticky notes.",
			},
		},
	},
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((element) => element.textContent),
		).toEqual(["Spacing", "Borders and radius", "Elevation", "Motion"]);
	},
});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
