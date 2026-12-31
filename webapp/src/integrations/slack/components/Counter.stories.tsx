import preview from "#.storybook/preview";

import { slackSurface } from "@/stories/integrations/slack-surface";
import { Counter } from "./Counter";

const meta = preview.meta({
	component: Counter,
	args: { count: 3 },
	decorators: [slackSurface],
	parameters: { layout: "centered" },
});
export const Default = meta.story();
export const Unread = meta.story({ args: { kind: "unread", count: 12 } });
export const Many = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { count: 1234 },
});
export const None = meta.story({ args: { count: 0 } });
