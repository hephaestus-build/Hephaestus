import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { HandoffFeed } from "./trail";

const meta = preview.meta({
	component: HandoffFeed,
	parameters: { layout: "padded" },
	decorators: [caption("HandoffFeed")],
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("2 frames across 1 page")).toBeVisible();
		await expect(canvas.queryByText(/Changed/u)).toBeNull();
	},
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
