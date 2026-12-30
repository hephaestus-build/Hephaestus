import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { notes } from "@/integrations/figma/foundations/fixtures";
import { StickyNote } from "@/integrations/figma/items/board/FigJam";

const meta = preview.meta({
	component: StickyNote,
	parameters: { layout: "padded" },
	decorators: [caption("StickyNote")],
	args: { note: notes[0] },
});
export const Default = meta.story({});
export const Votes = meta.story({
	args: { votes: ["up", "heart", "plus", "star", "heart", "up", "star"] },
});
export const Stamped = meta.story({ args: { note: notes[2] } });
export const Rectangle = meta.story({ args: { note: { ...notes[3], shape: "rectangle" } } });
export const Anonymous = meta.story({
	args: { note: { text: "Print directions", paper: "white" } },
});
export const Long = meta.story({
	args: {
		note: {
			text: "Can a hiker still find the route when there is no mobile signal and the phone is in airplane mode?",
			author: "Lea",
			paper: "orange",
		},
	},
});
export const Formatted = meta.story({ args: { note: { ...notes[1], strike: true, bold: true } } });
export const Compact = meta.story({ args: { note: notes[2], register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });

export const TextOnly = meta.story({
	args: { note: { text: "Check the route before leaving." } },
});

export const SubmittedFill = meta.story({
	args: { note: { text: "Check the trail after heavy rain." }, fill: "#233642" },
});
