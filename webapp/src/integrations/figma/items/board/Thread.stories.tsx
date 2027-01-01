import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { discussion } from "@/integrations/figma/foundations/fixtures";
import { CommentThread } from "./Collaboration";

const meta = preview.meta({
	component: CommentThread,
	parameters: { layout: "padded" },
	decorators: [caption("CommentThread")],
	args: { thread: discussion },
});
export const Default = meta.story({});
export const Resolved = meta.story({ args: { thread: { ...discussion, state: "RESOLVED" } } });
export const NoReply = meta.story({ args: { thread: { ...discussion, replies: [] } } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
