import preview from "#.storybook/preview";
import { DirectMessage } from "@/integrations/slack/foundations/Lifecycle/Scenes";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: DirectMessage,
	args: { register: "native" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("DirectMessage") },
});
export const Default = meta.story();
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
