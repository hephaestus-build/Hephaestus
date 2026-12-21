import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { LabelledBlock } from "./LabelledBlock";

const meta = preview.meta({
	component: LabelledBlock,
	parameters: { layout: "padded" },
	args: {
		label: "Current feedback",
		children: <p className="text-sm">The block’s content.</p>,
	},
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		// `region` takes a name only from `aria-labelledby`, so this fails unless the label names the block.
		const block = canvas.getByRole("region", { name: "Current feedback" });
		await expect(canvas.getByRole("heading", { level: 2, name: "Current feedback" })).toBeVisible();
		await expect(block).toHaveTextContent("The block’s content.");
	},
});

/** Inside a section that has its own heading, the label is one level down. */
export const InsideASection = meta.story({
	args: { as: "h3" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 3, name: "Current feedback" })).toBeVisible();
		canvas.getByRole("region", { name: "Current feedback" });
	},
});
