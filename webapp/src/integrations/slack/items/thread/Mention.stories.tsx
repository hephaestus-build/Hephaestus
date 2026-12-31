import preview from "#.storybook/preview";

import { slackSurface } from "@/stories/integrations/slack-surface";
import { Mention } from "./Mention";

const meta = preview.meta({
	component: Mention,
	args: { text: "@Iza Mora" },
	decorators: [slackSurface],
	parameters: { layout: "centered" },
});
export const Default = meta.story();
export const Attention = meta.story({ args: { kind: "attention" } });
export const Ambiguous = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { text: "@iza", kind: "ambiguous" },
});
export const Channel = meta.story({ args: { text: "#maps" } });
