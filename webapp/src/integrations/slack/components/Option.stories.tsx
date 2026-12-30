import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Option } from "./Option";

const meta = preview.meta({
	component: Option,
	args: { label: "Share in #maps", checked: true },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Option") },
});
export const Default = meta.story();
export const Unchecked = meta.story({ args: { checked: false } });
export const Mixed = meta.story({ args: { checked: "mixed" } });
export const Radio = meta.story({ args: { kind: "radio" } });
export const Description = meta.story({
	args: { description: "Everyone in the channel can read this report." },
});
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
