import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { ren } from "@/integrations/figma/foundations/fixtures";
import { Cursor } from "@/integrations/figma/items/board/Collaboration";

const meta = preview.meta({
	component: Cursor,
	parameters: { layout: "padded" },
	decorators: [caption("Cursor")],
	args: { person: ren },
});
export const Default = meta.story({});
export const Chat = meta.story({ args: { message: "Which route?" } });
export const Compact = meta.story({ args: { message: "I’ll test this one", register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
