import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { notes } from "@/integrations/figma/foundations/fixtures";
import { StickySelection } from "./StickySelection";

const meta = preview.meta({
	component: StickySelection,
	parameters: { layout: "padded" },
	decorators: [caption("StickySelection")],
	args: { note: notes[1], palette: true },
});
export const Default = meta.story({});
export const Overview = meta.story({ args: { zoom: "overview", palette: false } });
export const Detail = meta.story({ args: { zoom: "detail", palette: false } });
export const NoAuthor = meta.story({
	args: { note: { text: "Try another route", paper: "teal" } },
});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
