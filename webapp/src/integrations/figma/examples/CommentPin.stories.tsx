import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { sol } from "@/integrations/figma/foundations/fixtures";
import { CommentPin } from "@/integrations/figma/items/board/Collaboration";

const meta = preview.meta({
	component: CommentPin,
	parameters: { layout: "padded" },
	decorators: [caption("CommentPin")],
	args: { person: sol, read: "unread" },
});
export const Default = meta.story({});
export const Read = meta.story({ args: { read: "read" } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
