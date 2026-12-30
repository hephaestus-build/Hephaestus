import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Journey } from "./workshop";

const meta = preview.meta({
	component: Journey,
	parameters: { layout: "padded" },
	decorators: [caption("Journey")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
