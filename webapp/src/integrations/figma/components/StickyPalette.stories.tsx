import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { StickyPalette } from "./StickyPalette";

const meta = preview.meta({
	component: StickyPalette,
	parameters: { layout: "padded" },
	decorators: [caption("StickyPalette")],
	args: { selected: "yellow" },
});
export const Default = meta.story({});
export const White = meta.story({ args: { selected: "white" } });
export const Pink = meta.story({ args: { selected: "pink" } });
export const Gray = meta.story({ args: { selected: "gray" } });
export const Red = meta.story({ args: { selected: "red" } });
export const Orange = meta.story({ args: { selected: "orange" } });
export const Green = meta.story({ args: { selected: "green" } });
export const Teal = meta.story({ args: { selected: "teal" } });
export const Blue = meta.story({ args: { selected: "blue" } });
export const Violet = meta.story({ args: { selected: "violet" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
