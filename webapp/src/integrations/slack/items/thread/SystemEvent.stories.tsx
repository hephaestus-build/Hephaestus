import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { SystemEvent } from "./SystemEvent";

const meta = preview.meta({
	component: SystemEvent,
	args: { name: x.nori.name, action: "joined", channel: "maps", time: "8:50 AM" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("SystemEvent") },
});
export const Default = meta.story();
export const Hover = meta.story({ args: { hovered: true } });
export const Left = meta.story({ args: { action: "left" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
