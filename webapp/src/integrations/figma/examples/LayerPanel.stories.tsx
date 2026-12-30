import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { pages, layers } from "@/integrations/figma/foundations/fixtures";
import { LayerPanel } from "./DesignCanvas";

const meta = preview.meta({
	component: LayerPanel,
	parameters: { layout: "padded" },
	decorators: [caption("LayerPanel")],
	args: { pages, layers },
});
export const Default = meta.story({});
export const LayersOnly = meta.story({ args: { pages: undefined } });
export const Empty = meta.story({ args: { pages: [], layers: [] } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
