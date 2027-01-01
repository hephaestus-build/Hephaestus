import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Mention } from "./Mention";

const meta = preview.meta({
	component: Mention,
	args: { text: "@Iza Mora" },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Mention") },
});
export const Default = meta.story();
export const Attention = meta.story({ args: { kind: "attention" } });
export const Ambiguous = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { text: "@iza", kind: "ambiguous" },
});
export const Channel = meta.story({ args: { text: "#maps" } });
