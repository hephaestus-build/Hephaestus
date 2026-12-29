import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { BoardEntry } from "@/integrations/figma/items/board/Preview";

const meta = preview.meta({
	component: BoardEntry,
	parameters: { layout: "padded" },
	decorators: [caption("BoardEntry")],
	args: { kind: "sticky", text: "No signal after the first bend" },
});
export const Default = meta.story({});
export const Section = meta.story({ args: { kind: "section", text: "Interviews" } });
export const Shape = meta.story({ args: { kind: "shape", text: "At home" } });
export const Table = meta.story({ args: { kind: "table", text: "Table, 2 rows × 2 columns" } });
export const Cell = meta.story({ args: { kind: "cell", text: "Row 2, column 2" } });
export const Connector = meta.story({ args: { kind: "connector", text: "Try offline maps" } });
export const Text = meta.story({ args: { kind: "text" } });
export const Unknown = meta.story({ args: { kind: "other" } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
