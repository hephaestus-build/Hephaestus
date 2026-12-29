import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Editor } from "./trail";

const meta = preview.meta({
	component: Editor,
	parameters: { layout: "padded" },
	decorators: [caption("Editor")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
