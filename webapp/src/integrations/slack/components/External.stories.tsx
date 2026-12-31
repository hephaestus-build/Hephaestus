import preview from "#.storybook/preview";

import { slackSurface } from "@/stories/integrations/slack-surface";
import { External } from "./External";

const meta = preview.meta({
	component: External,
	args: { organization: "Ridge Transit" },
	decorators: [slackSurface],
	parameters: { layout: "padded" },
});
export const Default = meta.story();

export const Unnamed = meta.story({ args: { organization: true } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
