import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { FileBrowser } from "./FileBrowser";

const meta = preview.meta({
	component: FileBrowser,
	parameters: { layout: "padded" },
	decorators: [caption("FileBrowser")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
