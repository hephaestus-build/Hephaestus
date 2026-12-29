import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Stamp } from "./Stamp";

const meta = preview.meta({
	component: Stamp,
	parameters: { layout: "padded" },
	decorators: [caption("Stamp")],
	args: { kind: "heart" },
});
export const Default = meta.story({});
export const Fire = meta.story({ args: { kind: "flame" } });
export const Up = meta.story({ args: { kind: "up" } });
export const Down = meta.story({ args: { kind: "down" } });
export const Question = meta.story({ args: { kind: "question" } });
export const Plus = meta.story({ args: { kind: "plus" } });
export const Star = meta.story({ args: { kind: "star" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
