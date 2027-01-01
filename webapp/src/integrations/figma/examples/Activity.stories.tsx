import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { sol, lea } from "@/integrations/figma/foundations/fixtures";
import { FigmaActivity } from "@/integrations/figma/items/board/Collaboration";

const meta = preview.meta({
	component: FigmaActivity,
	parameters: { layout: "padded" },
	decorators: [caption("FigmaActivity")],
	args: { activity: { action: "ready", time: "Yesterday", actor: lea, target: "Copper Pass" } },
});
export const Default = meta.story({});
export const Completed = meta.story({
	args: {
		activity: { action: "completed", time: "1 hour ago", actor: sol, target: "Copper Pass" },
	},
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
