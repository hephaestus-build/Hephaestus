import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";
import { SlackConversation } from "./Conversation";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackConversation,
	args: {
		channel: x.maps,
		entries: x.timeline,
		tabs: ["Files & links", "Pins"],
		members: q.members,
	},
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Conversation") },
});
export const Default = meta.story();
export const Empty = meta.story({ args: { entries: [], tabs: undefined, members: undefined } });
export const External = meta.story({ args: { channel: { ...x.maps, external: "Ridge Transit" } } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
