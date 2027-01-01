import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { selection } from "@/integrations/figma/foundations/fixtures";
import { CapturedSection } from "@/integrations/figma/items/board/Preview";

const meta = preview.meta({
	component: CapturedSection,
	parameters: { layout: "padded" },
	decorators: [caption("CapturedSection")],
	args: { elements: selection, sectionId: "8:1" },
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Missing = meta.story({ args: { sectionId: "9:9" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
