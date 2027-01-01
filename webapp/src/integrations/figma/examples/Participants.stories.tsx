import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Participants } from "./workshop";

const meta = preview.meta({
	component: Participants,
	parameters: { layout: "padded" },
	decorators: [caption("Participants")],
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
