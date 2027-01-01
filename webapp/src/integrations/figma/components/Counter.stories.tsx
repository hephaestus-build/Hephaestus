import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Counter } from "./Counter";

const meta = preview.meta({
	component: Counter,
	parameters: { layout: "padded" },
	decorators: [caption("Counter")],
	args: { value: 12 },
});
export const Default = meta.story({});
export const Zero = meta.story({ args: { value: 0 } });
export const Large = meta.story({ args: { value: 1427 } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
