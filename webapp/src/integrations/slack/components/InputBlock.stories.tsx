import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { InputBlock } from "./InputBlock";

const meta = preview.meta({
	component: InputBlock,
	args: { label: "Route", placeholder: "Enter the route name" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("InputBlock") },
});
export const Default = meta.story();
export const Date = meta.story({
	args: { kind: "date", value: "June 9", label: "Incident date", optional: true },
});
export const Select = meta.story({ args: { kind: "select", value: "River route" } });
export const Multiline = meta.story({
	args: { kind: "multiline", label: "Description", value: "The map lost all four stops." },
});
export const Invalid = meta.story({ args: { issue: "Select a route." } });
export const Hint = meta.story({ args: { hint: "Use the name on the map." } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
