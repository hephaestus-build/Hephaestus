import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { ZoomControls } from "@/integrations/figma/items/board/BoardTools";

const meta = preview.meta({
	component: ZoomControls,
	parameters: { layout: "padded" },
	decorators: [caption("ZoomControls")],
});
export const Default = meta.story({});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
