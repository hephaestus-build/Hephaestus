import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { ChannelTabs } from "./ChannelTabs";

const meta = preview.meta({
	component: ChannelTabs,
	args: { extra: ["Files & links", "Bookmarks", { canvas: "Saved stops" }] },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("ChannelTabs") },
});
export const Default = meta.story();
export const Messages = meta.story({ args: { extra: [] } });
export const Pinned = meta.story({ args: { extra: ["Pins"] } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
