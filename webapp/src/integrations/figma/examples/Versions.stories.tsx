import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Versions } from "./trail";

const meta = preview.meta({
	component: Versions,
	parameters: { layout: "padded" },
	decorators: [caption("Versions")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
