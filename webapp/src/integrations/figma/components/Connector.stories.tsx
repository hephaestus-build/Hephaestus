import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Connector } from "@/integrations/figma/items/board/FigJam";

const meta = preview.meta({
	component: Connector,
	parameters: { layout: "padded" },
	decorators: [caption("Connector")],
	args: { connection: { route: "straight", label: "Save" } },
});
export const Default = meta.story({});
export const Bent = meta.story({ args: { connection: { route: "bent", label: "Try again" } } });
export const Curved = meta.story({ args: { connection: { route: "curved", label: "Later" } } });
export const Dashed = meta.story({ args: { connection: { route: "straight", line: "dashed" } } });
export const Compact = meta.story({
	args: { connection: { route: "curved", label: "Retry" }, register: "compact" },
});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
