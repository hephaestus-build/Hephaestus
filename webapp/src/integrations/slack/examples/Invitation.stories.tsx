import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { HuddleInvitation } from "./Huddle";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: HuddleInvitation,
	args: { from: x.iza, channel: "maps" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Invitation") },
});
export const Default = meta.story();
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
