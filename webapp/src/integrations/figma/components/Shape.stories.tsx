import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Shape } from "@/integrations/figma/items/board/FigJam";

const meta = preview.meta({
	component: Shape,
	parameters: { layout: "padded" },
	decorators: [caption("Shape")],
	args: { node: { shape: "diamond", label: "Space?", color: "yellow" } },
});
export const Default = meta.story({});
export const Start = meta.story({
	args: { node: { shape: "pill", label: "At home", color: "blue" } },
});
export const Step = meta.story({
	args: { node: { shape: "rectangle", label: "Save map", color: "green" } },
});
export const End = meta.story({
	args: { node: { shape: "ellipse", label: "Done", color: "teal" } },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
