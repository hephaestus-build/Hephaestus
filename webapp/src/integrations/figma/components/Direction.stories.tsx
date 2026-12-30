import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Direction } from "./Direction";

const meta = preview.meta({
	component: Direction,
	parameters: { layout: "padded" },
	decorators: [caption("Direction")],
	args: { flow: "horizontal" },
});
export const Default = meta.story({});
export const Vertical = meta.story({ args: { flow: "vertical" } });
export const Wrap = meta.story({ args: { flow: "wrap" } });
export const Grid = meta.story({ args: { flow: "grid" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
