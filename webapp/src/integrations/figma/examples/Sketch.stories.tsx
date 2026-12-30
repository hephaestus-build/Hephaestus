import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Sketch } from "./workshop";

const meta = preview.meta({
	component: Sketch,
	parameters: { layout: "padded" },
	decorators: [caption("Sketch")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
