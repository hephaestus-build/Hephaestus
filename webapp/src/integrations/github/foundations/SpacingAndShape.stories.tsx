import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { SpacingAndShape } from "./SpacingAndShape";

/** Use Primer spacing, corners and elevation to show which controls and comments belong together. */
const meta = preview.meta({ component: SpacingAndShape, parameters: { layout: "padded" } });
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const show = canvas.getByRole("button", { name: "Show details" });
		await userEvent.click(show);
		await expect(canvas.getByText(/original comparison/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Hide details" }));
		await expect(canvas.queryByText(/original comparison/u)).toBeNull();
	},
});
