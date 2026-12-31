import preview from "#.storybook/preview";

import { slackSurface } from "@/stories/integrations/slack-surface";
import { Badge } from "./Badge";

const meta = preview.meta({
	component: Badge,
	args: { kind: "App" },
	decorators: [slackSurface],
	parameters: { layout: "centered" },
});
export const Default = meta.story();
export const Workflow = meta.story({ args: { kind: "Workflow" } });
export const SingleChannel = meta.story({ args: { kind: "Single-Channel Guest" } });
export const MultiChannel = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { kind: "Multi-Channel Guest" },
});
