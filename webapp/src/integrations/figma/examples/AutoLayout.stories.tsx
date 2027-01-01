import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { autoLayout } from "@/integrations/figma/foundations/fixtures";
import { AutoLayout } from "./AutoLayout";

const meta = preview.meta({
	component: AutoLayout,
	parameters: { layout: "padded" },
	decorators: [caption("AutoLayout")],
	args: { layout: autoLayout },
});
export const Default = meta.story({});
export const Vertical = meta.story({
	args: {
		layout: { ...autoLayout, flow: "vertical", position: "center", horizontal: 8, vertical: 16 },
	},
});
export const Wrap = meta.story({
	args: { layout: { ...autoLayout, flow: "wrap", gap: "Auto", clip: false } },
});
export const Grid = meta.story({
	args: { layout: { ...autoLayout, flow: "grid", width: 216, height: 40 } },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
