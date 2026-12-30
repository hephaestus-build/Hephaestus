import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { notes } from "@/integrations/figma/foundations/fixtures";
import { JamCanvas, StickyNote } from "@/integrations/figma/items/board/FigJam";

const meta = preview.meta({
	component: JamCanvas,
	parameters: { layout: "padded" },
	decorators: [caption("JamCanvas")],
	args: { children: <StickyNote note={notes[2]} /> },
});
export const Default = meta.story({});
export const Overview = meta.story({ args: { zoom: "overview" } });
export const Detail = meta.story({ args: { zoom: "detail" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
