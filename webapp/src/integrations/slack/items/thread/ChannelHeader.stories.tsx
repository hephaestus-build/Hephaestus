import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { ChannelHeader } from "./ChannelHeader";

const meta = preview.meta({
	component: ChannelHeader,
	args: { channel: q.conversation.channel, tabs: q.conversation.tabs, members: q.members },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("ChannelHeader") },
});
export const Default = meta.story();
export const Minimal = meta.story({
	args: { channel: x.maps, tabs: undefined, members: undefined },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
