import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { ColorChip } from "./ColorChip";

const meta = preview.meta({
	component: ColorChip,
	parameters: { layout: "padded" },
	decorators: [caption("ColorChip")],
	args: { color: "forest" },
});
export const Default = meta.story({});
export const Sand = meta.story({ args: { color: "sand" } });
export const Mint = meta.story({ args: { color: "mint" } });
export const Night = meta.story({ args: { color: "night" } });
export const Sea = meta.story({ args: { color: "sea" } });
export const Translucent = meta.story({ args: { opacity: 65 } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
