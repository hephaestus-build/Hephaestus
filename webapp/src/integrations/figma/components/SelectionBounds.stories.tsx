import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { notes } from "@/integrations/figma/foundations/fixtures";
import { StickyNote } from "@/integrations/figma/items/board/FigJam";
import { SelectionBounds } from "./SelectionBounds";

const meta = preview.meta({
	component: SelectionBounds,
	parameters: { layout: "padded" },
	decorators: [caption("SelectionBounds")],
	args: { children: <StickyNote note={notes[0]} /> },
});
export const Default = meta.story({});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
