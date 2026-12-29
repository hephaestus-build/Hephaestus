import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { SlackReplies } from "./Message";
import { SlackThread } from "./Thread";
import { ThreadHeader } from "./ThreadHeader";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackThread,
	subcomponents: { SlackReplies, ThreadHeader },
	args: { thread: x.discussion },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Thread") },
});
export const Default = meta.story();
export const NoReplies = meta.story({ args: { thread: { ...x.discussion, replies: [] } } });
export const DeletedParent = meta.story({
	args: { thread: { ...x.discussion, root: { state: "deleted" } } },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });

export const ReplySummary = meta.story({
	render: ({ register }) => <SlackReplies replies={x.replies} register={register} />,
});
export const OneReply = meta.story({
	render: ({ register }) => <SlackReplies replies={{ count: 1 }} register={register} />,
});
export const EmptySummary = meta.story({
	render: ({ register }) => <SlackReplies replies={{ count: 0 }} register={register} />,
});
export const CompactSummary = meta.story({ ...ReplySummary.input, args: { register: "compact" } });
export const SummaryReflow = meta.story({
	...ReplySummary.input,
	globals: { viewport: { value: "reflow" } },
});
export const Header = meta.story({
	render: ({ thread }) => <ThreadHeader channel={thread.channel} />,
});
export const Following = meta.story({
	render: ({ thread }) => <ThreadHeader channel={thread.channel} notifications="on" />,
});
export const Quiet = meta.story({
	render: ({ thread }) => <ThreadHeader channel={thread.channel} notifications="off" />,
});
export const HeaderReflow = meta.story({
	...Header.input,
	globals: { viewport: { value: "reflow" } },
});
