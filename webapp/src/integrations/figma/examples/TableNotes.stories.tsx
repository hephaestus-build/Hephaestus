import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { TableNotes } from "./workshop";

const meta = preview.meta({
	component: TableNotes,
	parameters: { layout: "padded" },
	decorators: [caption("TableNotes")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
