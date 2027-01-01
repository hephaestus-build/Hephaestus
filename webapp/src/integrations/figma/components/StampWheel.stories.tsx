import preview from "#.storybook/preview";
import { StampWheel } from "@/integrations/figma/examples/workshop";
import { caption } from "@/integrations/figma/foundations/caption";

const meta = preview.meta({
	component: StampWheel,
	parameters: { layout: "padded" },
	decorators: [caption("StampWheel")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
