import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { RangeControls } from "./RangeControls";

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: RangeControls,
	decorators: [withStandardPage],
	args: {
		options: [
			{ value: "30d", label: "30 days" },
			{ value: "90d", label: "90 days" },
			{ value: "1y", label: "1 year" },
			{ value: "all", label: "All time" },
		],
		range: "30d",
		onRangeChange: fn(),
		updating: false,
	},
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		// The status region is there before anything is said in it, so what it says is announced.
		await expect(canvas.getByRole("status")).toBeEmptyDOMElement();
		await userEvent.click(canvas.getByRole("radio", { name: "90 days" }));
		await expect(args.onRangeChange).toHaveBeenCalledWith("90d");
	},
});

/** Past the first second of a load, the words appear where the reader just pressed. */
export const Updating = meta.story({
	args: { updating: true },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Updating…", undefined, { timeout: 3000 })).toBeVisible();
		await expect(canvas.getByRole("status")).toHaveTextContent("Updating…");
	},
});
