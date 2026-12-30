import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Workshop } from "./workshop";

const meta = preview.meta({
	component: Workshop,
	parameters: { layout: "padded" },
	decorators: [caption("Workshop")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
