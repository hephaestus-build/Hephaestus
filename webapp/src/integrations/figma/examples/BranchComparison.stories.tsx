import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { BranchComparison } from "./trail";

const meta = preview.meta({
	component: BranchComparison,
	parameters: { layout: "padded" },
	decorators: [caption("BranchComparison")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
