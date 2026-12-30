import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { boardExample } from "@/integrations/figma/foundations/fixtures";
import { BoardExcerpt } from "@/integrations/figma/items/board/Preview";

const meta = preview.meta({
	component: BoardExcerpt,
	parameters: { layout: "padded" },
	decorators: [caption("BoardExcerpt")],
	args: { kind: "design.board", text: "Connector from Home to nothing in the selection" },
});
export const Default = meta.story({});
export const Rich = meta.story({ args: { board: boardExample.facts.evidence.board } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
