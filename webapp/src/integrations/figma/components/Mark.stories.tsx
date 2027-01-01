import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Mark } from "./Mark";

const meta = preview.meta({
	component: Mark,
	parameters: { layout: "padded" },
	decorators: [caption("Mark")],
	args: { size: 32 },
});
export const Default = meta.story({});
export const Small = meta.story({ args: { size: 14 } });
export const Large = meta.story({ args: { size: 64 } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
