import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Properties } from "./DesignCanvas";

const meta = preview.meta({
	component: Properties,
	parameters: { layout: "padded" },
	decorators: [caption("Properties")],
	args: {
		title: "Text",
		items: [{ name: "Label", previous: "Save map", value: "Save map · 8 MB" }],
	},
});
export const Default = meta.story({});
export const Current = meta.story({ args: { items: [{ name: "Size", value: "16" }] } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
