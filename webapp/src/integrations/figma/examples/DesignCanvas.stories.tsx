import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { DesignCanvas } from "./DesignCanvas";
import { Variants } from "./trail";

const meta = preview.meta({
	component: DesignCanvas,
	parameters: { layout: "padded" },
	decorators: [caption("DesignCanvas")],
	args: { children: <Variants /> },
});
export const Default = meta.story({});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
