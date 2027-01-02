import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Prototype } from "./trail";

const meta = preview.meta({
	component: Prototype,
	parameters: { layout: "padded" },
	decorators: [caption("Prototype")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
