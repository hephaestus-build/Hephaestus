import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { LayerRow } from "./Design";

const meta = preview.meta({
	component: LayerRow,
	parameters: { layout: "padded" },
	decorators: [caption("LayerRow")],
	args: { layer: { kind: "instance", name: "Save map", selected: true } },
});
export const Default = meta.story({});
export const CurrentPage = meta.story({
	args: { layer: { kind: "page", name: "Routes", selected: true } },
});
export const Expanded = meta.story({
	args: { layer: { kind: "frame", name: "Copper Pass", expanded: true } },
});
export const Collapsed = meta.story({
	args: { layer: { kind: "section", name: "Routes", expanded: false } },
});
export const Hidden = meta.story({
	args: { layer: { kind: "box", name: "Old cover", visibility: "hidden" } },
});
export const Locked = meta.story({
	args: { layer: { kind: "vector", name: "Ridgeline", visibility: "locked" } },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
