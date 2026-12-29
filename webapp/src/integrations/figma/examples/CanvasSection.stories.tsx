import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { notes } from "@/integrations/figma/foundations/fixtures";
import { JamSection, StickyNote } from "@/integrations/figma/items/board/FigJam";

const meta = preview.meta({
	component: JamSection,
	parameters: { layout: "padded" },
	decorators: [caption("JamSection")],
	args: { name: "Trail interviews", children: <StickyNote note={notes[0]} /> },
});
export const Default = meta.story({});
export const LabelOnly = meta.story({ args: { children: undefined } });
export const Untitled = meta.story({ args: { name: undefined } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
