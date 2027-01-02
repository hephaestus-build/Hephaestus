import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Tally } from "./Tally";

const meta = preview.meta({
	component: Tally,
	parameters: { layout: "padded" },
	decorators: [caption("Tally")],
	args: { count: 7 },
});
export const Default = meta.story({});
export const One = meta.story({ args: { count: 1 } });
export const NoneCast = meta.story({ args: { count: 0 } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
