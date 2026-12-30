import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { notes, ren, boardExample } from "@/integrations/figma/foundations/fixtures";
import { FigJamBoard } from "./FigJam";

const meta = preview.meta({
	component: FigJamBoard,
	parameters: { layout: "padded" },
	decorators: [caption("FigJamBoard")],
	args: { board: boardExample.facts.evidence.board },
});
export const Default = meta.story({});
export const OneNote = meta.story({ args: { board: { notes: [notes[0]] } } });
export const Compact = meta.story({ args: { register: "compact" } });
export const CursorChat = meta.story({
	args: {
		board: {
			...boardExample.facts.evidence.board,
			cursors: [{ person: ren, message: "Let’s try it" }],
		},
	},
});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
