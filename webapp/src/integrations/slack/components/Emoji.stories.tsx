import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/fixtures";

import { slackSurface } from "@/stories/integrations/slack-surface";
import { Emoji } from "./Emoji";

const meta = preview.meta({
	component: Emoji,
	args: { emoji: x.emoji.tram },
	decorators: [slackSurface],
	parameters: { layout: "centered" },
});
export const Default = meta.story();
export const Unicode = meta.story({ args: { emoji: x.emoji.eyes } });
export const SkinTone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { emoji: x.emoji.thanks },
});
