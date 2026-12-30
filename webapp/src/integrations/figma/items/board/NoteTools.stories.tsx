import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { notes } from "@/integrations/figma/foundations/fixtures";
import { NoteTools } from "./NoteTools";

const meta = preview.meta({
	component: NoteTools,
	parameters: { layout: "padded" },
	decorators: [caption("NoteTools")],
	args: { note: notes[1] },
});
export const Default = meta.story({});
export const Bold = meta.story({ args: { note: { ...notes[0], bold: true } } });
export const Strike = meta.story({ args: { note: { ...notes[1], strike: true } } });
export const Anonymous = meta.story({ args: { note: { text: "Offline route", paper: "blue" } } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
