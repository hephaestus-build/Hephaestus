import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Sharing } from "@/integrations/figma/foundations/gallery";

const meta = preview.meta({
	component: Sharing,
	parameters: { layout: "padded" },
	decorators: [caption("Sharing")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
