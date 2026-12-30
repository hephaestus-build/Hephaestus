import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { JamTile } from "./workshop";

const meta = preview.meta({
	component: JamTile,
	parameters: { layout: "padded" },
	decorators: [caption("JamTile")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
