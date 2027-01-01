import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Badge } from "./Badge";

const meta = preview.meta({
	component: Badge,
	args: { kind: "App" },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Badge") },
});
export const Default = meta.story();
export const Workflow = meta.story({ args: { kind: "Workflow" } });
export const SingleChannel = meta.story({ args: { kind: "Single-Channel Guest" } });
export const MultiChannel = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { kind: "Multi-Channel Guest" },
});
