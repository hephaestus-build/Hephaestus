import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { VoteBoard } from "./workshop";

const meta = preview.meta({
	component: VoteBoard,
	parameters: { layout: "padded" },
	decorators: [caption("VoteBoard")],
	args: { phase: "results" },
});
export const Default = meta.story({});
export const Active = meta.story({ args: { phase: "voting" } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
