import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { AlignmentGrid } from "./AlignmentGrid";

const meta = preview.meta({
	component: AlignmentGrid,
	parameters: { layout: "padded" },
	decorators: [caption("AlignmentGrid")],
	args: { position: "top left" },
});
export const Default = meta.story({});
export const Center = meta.story({ args: { position: "center" } });
export const BottomRight = meta.story({ args: { position: "bottom right" } });
export const TopCenter = meta.story({ args: { position: "top center" } });
export const TopRight = meta.story({ args: { position: "top right" } });
export const MiddleLeft = meta.story({ args: { position: "middle left" } });
export const MiddleRight = meta.story({ args: { position: "middle right" } });
export const BottomLeft = meta.story({ args: { position: "bottom left" } });
export const BottomCenter = meta.story({ args: { position: "bottom center" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
