import preview from "#.storybook/preview";
import { Phone } from "@/integrations/slack/foundations/Lifecycle/Scenes";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: Phone,
	args: { register: "native" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Mobile") },
});
export const Default = meta.story();
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
