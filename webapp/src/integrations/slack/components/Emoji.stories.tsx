import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Emoji } from "./Emoji";

const meta = preview.meta({
	component: Emoji,
	args: { emoji: x.emoji.tram },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Emoji") },
});
export const Default = meta.story();
export const Unicode = meta.story({ args: { emoji: x.emoji.eyes } });
export const SkinTone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { emoji: x.emoji.thanks },
});
