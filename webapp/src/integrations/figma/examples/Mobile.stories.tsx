import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Phone } from "@/integrations/figma/foundations/gallery";

const meta = preview.meta({
	component: Phone,
	parameters: { layout: "padded" },
	decorators: [caption("Phone")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
