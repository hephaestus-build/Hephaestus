import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { BoardTools } from "./BoardTools";

const meta = preview.meta({
	component: BoardTools,
	parameters: { layout: "padded" },
	decorators: [caption("BoardTools")],
	args: { active: "pointer" },
});
export const Default = meta.story({});
export const Pen = meta.story({ args: { active: "pen" } });
export const Sticky = meta.story({ args: { active: "sticky" } });
export const Stamp = meta.story({ args: { active: "stamp" } });
export const Comment = meta.story({ args: { active: "comment" } });
export const Connector = meta.story({ args: { active: "connector" } });
export const Text = meta.story({ args: { active: "text" } });
export const Hand = meta.story({ args: { active: "hand" } });
export const Shape = meta.story({ args: { active: "shape" } });
export const Section = meta.story({ args: { active: "section" } });
export const Table = meta.story({ args: { active: "table" } });
export const Agent = meta.story({ args: { active: "agent" } });
export const Plus = meta.story({ args: { active: "plus" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
