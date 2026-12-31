import preview from "#.storybook/preview";
import { Mark } from "./Mark";

import { slackSurface } from "@/stories/integrations/slack-surface";

const meta = preview.meta({
	component: Mark,
	args: { size: 32, "aria-hidden": false },
	decorators: [slackSurface],
	parameters: { layout: "centered" },
});
export const Default = meta.story();
export const Small = meta.story({ globals: { viewport: { value: "reflow" } }, args: { size: 12 } });
export const Large = meta.story({ args: { size: 40 } });
