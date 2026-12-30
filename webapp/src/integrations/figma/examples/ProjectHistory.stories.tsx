import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { ProjectHistory } from "./trail";

const meta = preview.meta({
	component: ProjectHistory,
	parameters: { layout: "padded" },
	decorators: [caption("ProjectHistory")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
