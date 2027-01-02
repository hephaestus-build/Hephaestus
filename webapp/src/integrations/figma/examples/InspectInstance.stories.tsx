import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { InspectInstance } from "./InspectInstance";

const meta = preview.meta({
	component: InspectInstance,
	parameters: { layout: "padded" },
	decorators: [caption("InspectInstance")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
