import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { SpacingAndShape } from "./SpacingAndShape";

const meta = preview.meta({ component: SpacingAndShape });
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const [control] = canvas.getAllByRole("switch", { name: "Highlight changes" });
		if (!control) {
			throw new Error("Missing switch");
		}
		await expect(control).toBeChecked();
		await userEvent.click(control);
		await expect(control).not.toBeChecked();
		await userEvent.keyboard(" ");
		await expect(control).toBeChecked();
	},
});
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
